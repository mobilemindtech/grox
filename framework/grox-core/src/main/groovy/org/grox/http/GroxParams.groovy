package org.grox.http

import org.grox.core.Conversions

/**
 * Equivalente ao {@code GrailsParameterMap}: valores String ou List, conversão
 * tipada ({@code params.int('max')}) e acesso aninhado ({@code params.book.title}
 * para a chave {@code book.title}).
 * <p>{@code @POJO}: sem {@code GroovyObject}. No Groovy 6.0.0, atribuir uma propriedade dinâmica a um
 * {@code GroovyObject} ({@code params.max = 10} numa action) passa por {@code ScriptBytecodeAdapter.setProperty},
 * que chama {@code getClass().getMethod("setProperty", ...)} a cada vez: ~1 µs num Map, contra ~40 ns sem ele.
 */
@groovy.transform.CompileStatic
@groovy.transform.stc.POJO
class GroxParams extends grails.web.servlet.mvc.GrailsParameterMap {

    @Override
    Object get(Object key) {
        if (key instanceof GString) key = key.toString()
        if (containsKey(key)) return super.get(key)
        String prefix = String.valueOf(key) + '.'
        GroxParams nested = null
        for (Map.Entry<String, Object> e : entrySet()) {
            if (e.key.startsWith(prefix)) {
                if (nested == null) nested = new GroxParams()
                nested.put(e.key.substring(prefix.length()), e.value)
            }
        }
        nested
    }

    /**
     * {@code params.each { k, v -> }}: depois das entradas, os grupos ({@code item[0]} de {@code item[0].id}) com um Map no
     * valor, como no Grails, onde eles são entradas do mapa. Só no {@code each} da aplicação: links, binding e
     * {@code size()} continuam a ver cada parâmetro uma vez.
     */
    GroxParams each(Closure closure) {
        List<Map.Entry<String, Object>> all = new ArrayList<Map.Entry<String, Object>>(entrySet())
        Set<String> groups = new LinkedHashSet<String>()
        for (Map.Entry<String, Object> e : all) {
            int dot = e.key.indexOf('.')
            if (dot > 0) groups.add(e.key.substring(0, dot))
        }
        for (String g : groups) if (!containsKey(g)) all.add(new AbstractMap.SimpleEntry<String, Object>(g, get(g)))
        for (Map.Entry<String, Object> e : all) {
            if (closure.maximumNumberOfParameters == 2) closure.call(e.key, e.value)
            else closure.call(e)
        }
        this
    }

    private Object first(String name) {
        Object v = get(name)
        v instanceof List ? (((List) v) ? ((List) v)[0] : null) : v
    }

    private <T> T typed(String name, Class<T> type, T defaultValue) {
        Object v = first(name)
        T converted = v == null ? null : (T) Conversions.convert(v, type, Conversions.editors)
        converted != null ? converted : defaultValue
    }

    Integer 'int'(String name, Integer defaultValue = null) { typed(name, Integer, defaultValue) }

    Long 'long'(String name, Long defaultValue = null) { typed(name, Long, defaultValue) }

    Double 'double'(String name, Double defaultValue = null) { typed(name, Double, defaultValue) }

    Float 'float'(String name, Float defaultValue = null) { typed(name, Float, defaultValue) }

    Short 'short'(String name, Short defaultValue = null) { typed(name, Short, defaultValue) }

    Byte 'byte'(String name, Byte defaultValue = null) { typed(name, Byte, defaultValue) }

    BigDecimal bigDecimal(String name, BigDecimal defaultValue = null) { typed(name, BigDecimal, defaultValue) }

    Boolean 'boolean'(String name, Boolean defaultValue = null) {
        Object v = first(name)
        if (v == null) return defaultValue
        String s = v.toString().trim().toLowerCase()
        if (s == 'true' || s == 'on' || s == 'yes' || s == '1') return true
        if (s == 'false' || s == 'off' || s == 'no' || s == '0') return false
        defaultValue
    }

    List list(String name) {
        Object v = get(name)
        v == null ? [] : (v instanceof Collection ? new ArrayList((Collection) v) : [v])
    }

    Date date(String name, String format = null) {
        Object v = first(name)
        if (v == null) return null
        if (format) {
            try {
                return new java.text.SimpleDateFormat(format).parse(v.toString())
            } catch (java.text.ParseException ignored) {
                return null
            }
        }
        (Date) Conversions.convert(v, Date, Conversions.editors)
    }
}
