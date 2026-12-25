package org.grox.compiler

import groovy.transform.CompileStatic
import org.codehaus.groovy.ast.ClassHelper
import org.codehaus.groovy.ast.ClassNode
import org.codehaus.groovy.ast.CodeVisitorSupport
import org.codehaus.groovy.ast.FieldNode
import org.codehaus.groovy.ast.MethodNode
import org.codehaus.groovy.ast.expr.ArgumentListExpression
import org.codehaus.groovy.ast.expr.ClassExpression
import org.codehaus.groovy.ast.expr.ClosureExpression
import org.codehaus.groovy.ast.expr.Expression
import org.codehaus.groovy.ast.expr.MethodCall
import org.codehaus.groovy.ast.expr.MethodCallExpression
import org.codehaus.groovy.ast.expr.PropertyExpression
import org.codehaus.groovy.ast.expr.StaticMethodCallExpression
import org.codehaus.groovy.ast.expr.VariableExpression
import org.codehaus.groovy.transform.stc.AbstractTypeCheckingExtension
import org.codehaus.groovy.transform.stc.StaticTypeCheckingVisitor
import org.codehaus.groovy.transform.stc.StaticTypesMarker
import org.grox.data.GormEntity
import org.grox.data.query.CriteriaBuilder
import org.grox.http.FlashScope
import org.grox.http.GroxRequest
import org.grox.http.GroxSession
import org.grox.view.taglib.TagNamespace
import org.grox.web.api.ControllerApi

/**
 * Verificação de tipos do {@code @GrailsCompileStatic}/{@code @GrailsTypeChecked}. Deixa dinâmico só o que o framework
 * resolve em runtime, como as extensões do Grails:
 * <ul>
 *   <li>dynamic finders ({@code Livro.findByTitulo}), com o tipo de retorno conforme o prefixo;</li>
 *   <li>{@code addTo*}/{@code removeFrom*} das domain classes;</li>
 *   <li>closures de criteria ({@code withCriteria}, {@code createCriteria().list}), de {@code render}/{@code withFormat}
 *       nos controllers e as DSLs estáticas da domain class ({@code constraints}, {@code mapping}...);</li>
 *   <li>{@code livro.autorId}, o id da associação para-um;</li>
 *   <li>atributos de {@code flash}, {@code session} e {@code request} lidos como propriedade;</li>
 *   <li>chamadas num namespace de TagLib ({@code g.message(...)}).</li>
 * </ul>
 * Todo o resto (método, propriedade ou tipo errado) é erro de compilação.
 */
@CompileStatic
class GroxTypeCheckingExtension extends AbstractTypeCheckingExtension {

    private static final ClassNode GORM_ENTITY = ClassHelper.make(GormEntity)
    private static final ClassNode CONTROLLER_API = ClassHelper.make(ControllerApi)
    private static final ClassNode CRITERIA = ClassHelper.make(CriteriaBuilder)
    private static final ClassNode TAG_NAMESPACE = ClassHelper.make(TagNamespace)
    private static final List<ClassNode> ATTRIBUTE_SCOPES = [ClassHelper.make(FlashScope), ClassHelper.make(GroxSession), ClassHelper.make(GroxRequest)]
    /** Closures estáticos da domain class que o GORM executa com um delegate próprio. */
    static final Set<String> DOMAIN_DSLS = ['constraints', 'mapping', 'hibernateFilters'] as Set
    private static final Set<String> CONTROLLER_BUILDERS = ['render', 'withFormat'] as Set

    /** Closures (e os aninhados neles) cujo delegate só existe em runtime. */
    private final Set<ClosureExpression> dsl = Collections.newSetFromMap(new IdentityHashMap<ClosureExpression, Boolean>())

    GroxTypeCheckingExtension(StaticTypeCheckingVisitor visitor) {
        super(visitor)
    }

    @Override
    boolean beforeVisitClass(ClassNode cn) {
        if (isDomain(cn)) {
            for (FieldNode f : cn.fields) {
                if (f.static && f.name in DOMAIN_DSLS && f.initialValueExpression != null) markDsl(f.initialValueExpression)
            }
        }
        false
    }

    @Override
    boolean beforeMethodCall(MethodCall call) {
        if (runtimeBuilder(call)) markDsl(call.arguments)
        false
    }

    /**
     * Dentro de uma DSL, chamada sem objeto é sempre dinâmica, mesmo que o nome exista na classe de fora: quem resolve
     * primeiro é o delegate ({@code projections { count() }} não pode virar o {@code count()} da domain class).
     */
    @Override
    void afterMethodCall(MethodCall call) {
        if (!insideDsl() || !(call instanceof Expression)) return
        Expression e = (Expression) call
        if (e.getNodeMetaData(StaticTypesMarker.DYNAMIC_RESOLUTION) != null) return
        if (call instanceof MethodCallExpression ? ((MethodCallExpression) call).implicitThis : call instanceof StaticMethodCallExpression) {
            e.removeNodeMetaData(StaticTypesMarker.DIRECT_METHOD_CALL_TARGET)
            // o tipo inferido continua valendo para quem usa o resultado (ex.: um método da própria classe)
            e.putNodeMetaData(StaticTypesMarker.DIRECT_METHOD_CALL_TARGET, makeDynamic(call, getType(e) ?: ClassHelper.OBJECT_TYPE))
        }
    }

    @Override
    List<MethodNode> handleMissingMethod(ClassNode receiver, String name, ArgumentListExpression args, ClassNode[] argTypes, MethodCall call) {
        ClassNode type = null
        ClassNode statically = staticReceiver(receiver)
        if (insideDsl() && implicit(call)) {
            type = ClassHelper.OBJECT_TYPE
        } else if (statically != null && isDomain(statically)) {
            type = finderType(statically, name)
        } else if (isDomain(receiver)) {
            // sem objeto, num método estático ou de instância da própria domain class, o finder também vale
            type = implicit(call) ? finderType(receiver, name) : null
            if (type == null && relation(receiver, name)) type = receiver
        } else if (isA(receiver, TAG_NAMESPACE)) {
            type = ClassHelper.OBJECT_TYPE
        }
        type == null ? Collections.<MethodNode> emptyList() : Collections.singletonList(makeDynamic(call, type))
    }

    @Override
    boolean handleUnresolvedVariableExpression(VariableExpression v) {
        if (!insideDsl()) return false
        makeDynamic(v)
        true
    }

    /** {@code livro.autorId} (o id da associação para-um), {@code flash.message}, {@code session.usuario}, {@code request.foo}: atributos que só existem em runtime. */
    @Override
    boolean handleUnresolvedProperty(PropertyExpression p) {
        ClassNode type = getType(p.objectExpression)
        if (!ATTRIBUTE_SCOPES.any { isA(type, it) } && !associationId(type, p.propertyAsString)) return false
        makeDynamic(p)
        true
    }

    // --- o que é liberado ---

    private boolean runtimeBuilder(MethodCall call) {
        String name = call.methodAsString
        if (name == null) return false
        if (call instanceof StaticMethodCallExpression) return name == 'withCriteria' && isDomain(call.ownerType)
        if (!(call instanceof MethodCallExpression)) return false
        MethodCallExpression m = (MethodCallExpression) call
        ClassNode current = enclosingClassNode
        if (m.implicitThis) {
            return name == 'withCriteria' && isDomain(current) || name in CONTROLLER_BUILDERS && isA(current, CONTROLLER_API)
        }
        Expression obj = m.objectExpression
        if (obj instanceof ClassExpression) return name == 'withCriteria' && isDomain(obj.type)
        if (obj instanceof VariableExpression && ((VariableExpression) obj).thisExpression) {
            return name in CONTROLLER_BUILDERS && isA(current, CONTROLLER_API)
        }
        if (obj instanceof MethodCallExpression && ((MethodCallExpression) obj).methodAsString == 'createCriteria') return true
        // def c = Livro.createCriteria(); c.list { }: o tipo inferido na atribuição
        obj instanceof VariableExpression && isA(getType(obj), CRITERIA)
    }

    /** O tipo que o dynamic finder devolve, ou null se o nome não é de um finder. */
    private ClassNode finderType(ClassNode domain, String name) {
        if (name ==~ /(findAll|listOrder)(By|[A-Z]).*/) return parameterizedType(ClassHelper.LIST_TYPE, domain)
        if (name ==~ /countBy[A-Z].*/) return ClassHelper.Long_TYPE
        name ==~ /find(By|OrCreateBy|OrSaveBy|[A-Z]).*/ ? domain : null
    }

    /** {@code addToLivros}/{@code removeFromLivros}, só com uma associação que existe. */
    private static boolean relation(ClassNode domain, String name) {
        String prop = name.startsWith('addTo') ? name.substring(5) : name.startsWith('removeFrom') ? name.substring(10) : null
        if (!prop) return false
        prop = prop.uncapitalize()
        for (ClassNode c = domain; c != null; c = c.superClass) {
            if (c.getProperty(prop) != null || c.getField(prop) != null || c.getGetterMethod('get' + prop.capitalize()) != null) return true
        }
        false
    }

    /** {@code autorId}, com {@code autor} de um tipo que é domain class. */
    private static boolean associationId(ClassNode domain, String name) {
        if (!name?.endsWith('Id') || !isDomain(domain)) return false
        String prop = name.substring(0, name.length() - 2)
        for (ClassNode c = domain; c != null; c = c.superClass) {
            if (c.getProperty(prop) != null) return isDomain(c.getProperty(prop).type)
            if (c.getGetterMethod('get' + prop.capitalize()) != null) return isDomain(c.getGetterMethod('get' + prop.capitalize()).returnType)
        }
        false
    }

    // --- apoio ---

    private void markDsl(Expression e) {
        e.visit(new CodeVisitorSupport() {
            @Override
            void visitClosureExpression(ClosureExpression c) {
                dsl.add(c)
                super.visitClosureExpression(c)
            }
        })
    }

    private boolean insideDsl() {
        enclosingClosure != null && dsl.contains(enclosingClosure.closureExpression)
    }

    private static boolean implicit(MethodCall call) {
        call instanceof StaticMethodCallExpression || (call instanceof MethodCallExpression && ((MethodCallExpression) call).implicitThis)
    }

    /** O T de um receptor {@code Class<T>} (chamada estática), ou null. */
    private static ClassNode staticReceiver(ClassNode receiver) {
        receiver == ClassHelper.CLASS_Type && receiver.genericsTypes ? receiver.genericsTypes[0].type : null
    }

    private static boolean isDomain(ClassNode cn) {
        isA(cn, GORM_ENTITY)
    }

    private static boolean isA(ClassNode cn, ClassNode type) {
        cn != null && (cn == type || cn.isDerivedFrom(type) || cn.implementsInterface(type))
    }
}
