package org.grox.core

import java.util.concurrent.ConcurrentHashMap

/**
 * Injeção de dependências por nome de propriedade, como no Grails ({@code def usuarioService}).
 * As propriedades injetáveis de cada classe são calculadas uma vez (controllers no modo
 * {@code request} são instanciados a cada requisição).
 */
class Autowirer {

    final Map<String, Object> beans
    final Config config
    private final Map<Class, List<List>> plan = new ConcurrentHashMap<>()
    private final Map<Class, List<List>> values = new ConcurrentHashMap<>()

    Autowirer(Map<String, Object> beans, Config config = null) {
        this.beans = beans
        this.config = config
    }

    /**
     * Estático: chamado a cada requisição nos controllers {@code concurrency: 'request'}. Dinâmico, o
     * {@code setProperty} recebia tipos diferentes de propriedade e o Groovy religava a chamada a cada
     * injeção (perfil JFR: ~30% do custo de uma action simples).
     */
    @groovy.transform.CompileStatic
    Object autowire(Object target) {
        Class c = target.getClass()
        List<List> injections = plan.get(c)
        if (injections == null) {
            injections = planFor(target)
            plan.put(c, injections)
        }
        for (List inj : injections) ((MetaProperty) inj[0]).setProperty(target, inj[1])
        List<List> configValues = values.get(c)
        if (configValues == null) {
            configValues = valuesFor(c)
            values.put(c, configValues)
        }
        for (List v : configValues) ((java.lang.reflect.Field) v[0]).set(target, v[1])
        target
    }

    static final java.util.regex.Pattern VALUE_PLACEHOLDER = ~/\$\{([^:}]+)(?::([^}]*))?\}/

    /**
     * Campos com {@code @Value('${chave:padrão}')} do Spring (na classe e nas superclasses): o valor vem da
     * configuração, convertido para o tipo do campo. Um texto com placeholders no meio é montado com eles; sem a
     * chave e sem padrão, falha como no Spring. SpEL ({@code #{...}}) não é suportado.
     */
    private List<List> valuesFor(Class c) {
        List<List> result = []
        for (Class k = c; k != null && k != Object; k = k.superclass) {
            for (java.lang.reflect.Field f : k.declaredFields) {
                def ann = f.annotations.find { it.annotationType().name == 'org.springframework.beans.factory.annotation.Value' }
                if (ann == null) continue
                f.accessible = true
                result << [f, valueOf((String) ann.value(), f.type, "${k.simpleName}.${f.name}")]
            }
        }
        result
    }

    private Object valueOf(String expression, Class type, String where) {
        if (expression.startsWith('#{')) throw new IllegalStateException("@Value em ${where}: SpEL não suportado (${expression})")
        def whole = VALUE_PLACEHOLDER.matcher(expression)
        if (whole.matches()) {
            Object v = lookup(whole.group(1).trim())
            if (v == null) v = whole.group(2)
            if (v == null) throw new IllegalStateException("@Value em ${where}: a chave '${whole.group(1)}' não está na configuração")
            return Config.convert(v, type)
        }
        String text = expression.replaceAll(VALUE_PLACEHOLDER) { List<String> m ->
            Object v = lookup(m[1].trim())
            if (v == null) v = m[2]
            if (v == null) throw new IllegalStateException("@Value em ${where}: a chave '${m[1]}' não está na configuração")
            v.toString()
        }
        Config.convert(text, type)
    }

    private Object lookup(String key) {
        Object v = System.getProperty(key)
        if (v == null && config != null) v = config.get(key)
        v instanceof Map ? null : v
    }

    /** Métodos {@code @PostConstruct} (sem argumentos) do bean, da superclasse para a subclasse, como no Spring. */
    static void postConstruct(Object bean) {
        List<Class> hierarchy = []
        for (Class c = org.grox.core.ClassUtils.userClass(bean.getClass()); c != null && c != Object; c = c.superclass) hierarchy.add(0, c)
        for (Class c : hierarchy) {
            for (java.lang.reflect.Method m : c.declaredMethods) {
                if (m.parameterCount == 0 && m.isAnnotationPresent(jakarta.annotation.PostConstruct)) {
                    m.accessible = true
                    try {
                        m.invoke(bean)
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.cause
                    }
                }
            }
        }
    }

    private List<List> planFor(Object target) {
        List<List> result = []
        for (MetaProperty mp : target.metaClass.properties) {
            Object bean = beans[mp.name]
            if (bean == null) continue
            if (!(mp instanceof MetaBeanProperty) || ((MetaBeanProperty) mp).setter == null) continue
            if (mp.type != Object && !mp.type.isInstance(bean)) continue
            result << [mp, bean]
        }
        result
    }
}
