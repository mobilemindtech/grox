package org.grox.data

import grails.gorm.multitenancy.CurrentTenant
import grails.gorm.multitenancy.Tenant
import grails.gorm.multitenancy.Tenants
import grails.gorm.multitenancy.WithoutTenant
import grails.gorm.transactions.NotTransactional
import grails.gorm.transactions.ReadOnly
import grails.gorm.transactions.Transactional
import groovy.transform.CompileStatic
import org.grox.service.ServiceAdvice
import org.grox.service.ServiceInterceptor
import org.grox.service.ServiceInvocation
import org.springframework.transaction.annotation.Propagation

import java.lang.reflect.AnnotatedElement
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Services do GORM:
 * <ul>
 *   <li>{@code @Transactional}/{@code @ReadOnly} (classe ou método; do GORM ou do Spring): chamada dentro de
 *       {@code withTransaction}; com {@code propagation = REQUIRES_NEW}, {@code withNewTransaction}
 *       (sessão e transação novas); SUPPORTS, NOT_SUPPORTED e NEVER não abrem transação;</li>
 *   <li>{@code @WithoutTenant}/{@code @CurrentTenant}/{@code @Tenant({ id })}, por fora da transação.</li>
 * </ul>
 */
class GormServiceInterceptor implements ServiceInterceptor {

    int getOrder() { 100 }

    /** Estático e numa passada só sobre os métodos: roda para todo service, com ou sem anotação, em cada subida e recarga. */
    @Override
    @CompileStatic
    Map<String, ServiceAdvice> advices(Class<?> type, Object target, Set<String> methods) {
        Map<String, ServiceAdvice> result = new LinkedHashMap<>()
        Map<String, Marks> marks = marksOf(type, methods)
        for (String name : methods) {
            Marks m = marks.get(name)
            if (m == null || (m.propagation == null && m.tenant == null)) continue
            result.put(name, interceptor(type, target, name, m.propagation, m.readOnly, m.tenant))
        }
        result
    }

    /**
     * O advice de cada método, com o read-only resolvido uma vez. Lambda nativa: chamada direta pelo proxy. A closure
     * da chamada só é criada para as APIs que a recebem ({@code withTransaction}, {@code Tenants.withId}).
     */
    @CompileStatic
    private static ServiceAdvice interceptor(Class<?> type, Object target, String name, Propagation propagation, boolean ro, Object mode) {
        ServiceAdvice advice
        if (mode == null) {
            advice = (ServiceInvocation tx) -> transaction(type, name, propagation, ro, { -> tx.proceed() })
        } else if (propagation == null) {
            advice = (ServiceInvocation tenant) -> withTenant(mode, target, { -> tenant.proceed() })
        } else {
            advice = (ServiceInvocation both) -> withTenant(mode, target, { -> transaction(type, name, propagation, ro, { -> both.proceed() }) })
        }
        advice
    }

    private static Object transaction(Class<?> type, String name, Propagation propagation, boolean readOnly, Closure body) {
        Persistence.withPropagation(propagation, readOnly, "${type.simpleName}.${name}".toString(), body)
    }

    private static Object withTenant(Object mode, Object target, Closure body) {
        if (mode == 'without') return Tenants.withoutId(body)
        if (mode == 'current') return Tenants.withCurrent(body)
        Closure tenantOf = (Closure) ((Class) mode).getDeclaredConstructor(Object, Object).newInstance(target, target)
        Tenants.withId((Serializable) tenantOf.call(), body)
    }

    /** O que as anotações dizem de um nome de método (as sobrecargas compartilham). */
    @CompileStatic
    static final class Marks {
        /** Nula fora de transação. */
        Propagation propagation
        boolean readOnly
        /** {@code 'without'}, {@code 'current'}, a closure do {@code @Tenant} ou null. */
        Object tenant
        private boolean notTransactional
    }

    /**
     * As marcas dos métodos em {@code methods} que têm alguma. A anotação do método prevalece sobre a da classe, que
     * vale para os públicos declarados nela; {@code @NotTransactional} tira o método da transação. O
     * {@code Class.getMethods()} copia o array a cada chamada: é lido uma vez.
     */
    @CompileStatic
    static Map<String, Marks> marksOf(Class<?> type, Set<String> methods) {
        Map<String, Marks> result = new HashMap<>()
        for (Method m : type.methods) {
            if (m.annotations.length == 0 || !methods.contains(m.name)) continue
            boolean notTransactional = m.isAnnotationPresent(NotTransactional)
            Propagation propagation = propagationOf(m)
            Object tenant = modeOf(m)
            if (!notTransactional && propagation == null && tenant == null) continue
            Marks marks = result.get(m.name)
            if (marks == null) result.put(m.name, marks = new Marks())
            if (notTransactional) marks.notTransactional = true
            if (marks.propagation == null && propagation != null) {
                marks.propagation = propagation
                marks.readOnly = readOnlyOf(m)
            }
            if (marks.tenant == null) marks.tenant = tenant
        }
        Propagation classPropagation = propagationOf(type)
        Object classTenant = modeOf(type)
        if (classPropagation != null || classTenant != null) {
            boolean classReadOnly = readOnlyOf(type)
            Set<String> declared = new HashSet<>()
            for (Method m : type.declaredMethods) {
                if (Modifier.isPublic(m.modifiers) && methods.contains(m.name)) declared.add(m.name)
            }
            for (String name : declared) {
                Marks marks = result.get(name)
                if (marks == null) result.put(name, marks = new Marks())
                if (marks.propagation == null && classPropagation != null) {
                    marks.propagation = classPropagation
                    marks.readOnly = classReadOnly
                }
                if (marks.tenant == null) marks.tenant = classTenant
            }
        }
        for (Marks marks : result.values()) if (marks.notTransactional) marks.propagation = null
        result
    }

    @CompileStatic
    private static boolean readOnlyOf(AnnotatedElement e) {
        if (e.isAnnotationPresent(ReadOnly)) return true
        Transactional gorm = e.getAnnotation(Transactional)
        if (gorm != null) return gorm.readOnly()
        def spring = e.getAnnotation(org.springframework.transaction.annotation.Transactional)
        spring != null && spring.readOnly()
    }

    /** {@code @Transactional}/{@code @ReadOnly} do GORM ou {@code @Transactional} do Spring. */
    @CompileStatic
    private static Propagation propagationOf(AnnotatedElement e) {
        Transactional gorm = e.getAnnotation(Transactional)
        if (gorm != null) return gorm.propagation()
        if (e.isAnnotationPresent(ReadOnly)) return Propagation.REQUIRED
        e.getAnnotation(org.springframework.transaction.annotation.Transactional)?.propagation()
    }

    /** {@code @WithoutTenant} / {@code @CurrentTenant} / {@code @Tenant({ id })} (método ou classe). */
    @CompileStatic
    private static Object modeOf(AnnotatedElement e) {
        if (e.isAnnotationPresent(WithoutTenant)) return 'without'
        if (e.isAnnotationPresent(CurrentTenant)) return 'current'
        e.getAnnotation(Tenant)?.value()
    }
}
