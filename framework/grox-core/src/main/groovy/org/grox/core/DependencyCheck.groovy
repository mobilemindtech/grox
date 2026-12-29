package org.grox.core

import groovy.transform.CompileStatic
import groovy.util.logging.Slf4j
import org.springframework.beans.factory.annotation.Autowired

import java.lang.reflect.Field
import java.lang.reflect.Modifier

/**
 * Verificação da injeção ({@code grox.di.check}): propriedades que parecem dependências e ficaram nulas. A injeção é
 * por nome, então um {@code def usuarioServce} ou um tipo que não é o do bean não dá erro: a propriedade fica
 * {@code null} e só falha quando a action a usa.
 * <p>Parece dependência a propriedade com nome terminado em {@code Service} ou com {@code @Autowired}. Roda no fim da
 * subida, com todos os beans (services, {@code resources.groovy}, módulos): o que a app preencheu por conta própria
 * ({@code @PostConstruct}, inicializador, BootStrap) não é acusado. Só olha as classes dos pacotes da aplicação.
 */
@Slf4j
@CompileStatic
class DependencyCheck {

    static final String KEY = 'grox.di.check'

    static enum Mode { OFF, WARN, FAIL }

    private static final class Suspect {
        final Object target
        final Field field
        final String message

        Suspect(Object target, Field field, String message) {
            this.target = target
            this.field = field
            this.message = message
        }
    }

    final Mode mode
    private final List<Suspect> suspects = []
    private boolean finished

    /** Pacotes da aplicação (com os subpacotes); null verifica qualquer classe. */
    private final List<String> packages

    DependencyCheck(Mode mode, List<String> packages = null) {
        this.mode = mode
        this.packages = packages
    }

    /** {@code off}, {@code warn} ou {@code fail}; o padrão é {@code warn} em development e {@code off} nos demais. */
    static Mode modeOf(Config config, boolean development) {
        // no YAML, off sem aspas é o booleano false
        String value = config.get(KEY)?.toString()?.trim()?.toLowerCase()
        if (!value) return development ? Mode.WARN : Mode.OFF
        if (value == 'false') return Mode.OFF
        Mode mode = Mode.values().find { Mode m -> m.name().toLowerCase() == value }
        if (mode == null) throw new IllegalArgumentException("${KEY}: valor inválido '${value}' (use off, warn ou fail)")
        mode
    }

    /** Chamado uma vez por classe, depois da injeção na primeira instância. */
    synchronized void inspect(Object target, Map<String, Object> beans) {
        if (mode == Mode.OFF) return
        for (MetaProperty mp : target.metaClass.properties) {
            if (!(mp instanceof MetaBeanProperty)) continue
            MetaBeanProperty property = (MetaBeanProperty) mp
            if (property.setter == null) continue
            Field field = fieldOf(target.getClass(), mp.name)
            if (field == null || Modifier.isStatic(field.modifiers) || !fromApplication(field.declaringClass)) continue
            Autowired autowired = field.getAnnotation(Autowired)
            if (autowired != null ? !autowired.required() : !(mp.name.length() > 7 && mp.name.endsWith('Service'))) continue
            Object bean = beans.get(mp.name)
            if (bean != null && (mp.type === Object || mp.type.isInstance(bean))) continue
            String where = "${field.declaringClass.name}.${mp.name}"
            String message = bean == null ? "${where}: não há bean '${mp.name}'"
                    : "${where}: o bean '${mp.name}' é ${ClassUtils.userClass(bean.getClass()).name}, e a propriedade é ${mp.type.name}"
            Suspect s = new Suspect(target, field, message)
            if (!finished) suspects.add(s)
            else if (unset(s)) log.warn("Injeção: ${message}; a propriedade fica null") // command object, já atendendo
        }
    }

    /** Fim da subida: avisa ou, com {@code fail}, falha com todas as pendências de uma vez. */
    synchronized void finish() {
        finished = true
        // a superclasse comum a vários artefatos aparece uma vez
        List<String> problems = suspects.findAll { Suspect s -> unset(s) }.collect { Suspect s -> s.message }.unique().sort()
        suspects.clear()
        if (problems.empty) return
        String text = "Injeção: ${problems.size()} dependência(s) sem bean, que ficam null:\n  - ${problems.join('\n  - ')}"
        if (mode == Mode.FAIL) throw new IllegalStateException(text)
        log.warn(text)
    }

    /** Só o código da app e das bibliotecas dela: as classes do framework e de terceiros tratam a falta do bean. */
    private boolean fromApplication(Class<?> c) {
        if (packages == null || !c.packageName) return true
        for (String p : packages) if (c.packageName == p || c.packageName.startsWith(p + '.')) return true
        false
    }

    /** O {@code MetaBeanProperty.field} é nulo nas propriedades herdadas (o campo é privado da superclasse). */
    private static Field fieldOf(Class<?> type, String name) {
        for (Class<?> c = type; c != null && c !== Object; c = c.superclass) {
            for (Field f : c.declaredFields) if (f.name == name) return f
        }
        null
    }

    /** Pelo campo, não pelo getter: um getter da app pode ter efeito colateral. */
    private static boolean unset(Suspect s) {
        s.field.accessible = true
        s.field.get(s.target) == null
    }
}
