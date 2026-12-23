package org.grox.management

import groovy.transform.CompileStatic

/**
 * Métricas lidas na hora da coleta (JVM, pool de conexões, jobs), escritas pelos módulos em
 * {@code GroxModule.metrics(MetricWriter)}. Saem agrupadas por nome, como o formato do Prometheus exige, e no
 * {@code /metrics} como mapa.
 */
@CompileStatic
class MetricWriter {

    private static class Family {
        String type
        final Map<String, Number> samples = new LinkedHashMap<>()
    }

    private final Map<String, Family> families = new LinkedHashMap<>()

    /** Valor que sobe e desce. */
    void gauge(String name, Number value, Map<String, ?> labels = Collections.<String, Object> emptyMap()) {
        add(name, 'gauge', value, labels)
    }

    /** Valor que só cresce desde a subida (termine o nome com {@code _total}, {@code _sum} ou {@code _count}). */
    void counter(String name, Number value, Map<String, ?> labels = Collections.<String, Object> emptyMap()) {
        add(name, 'counter', value, labels)
    }

    private void add(String name, String type, Number value, Map<String, ?> labels) {
        if (value == null) return
        Family f = families.get(name)
        if (f == null) {
            f = new Family()
            f.type = type
            families.put(name, f)
        }
        List<String> parts = new ArrayList<>()
        for (Map.Entry<String, ?> e : labels.entrySet()) parts.add(e.key + '="' + escape(String.valueOf(e.value)) + '"')
        f.samples.put(parts.isEmpty() ? '' : '{' + String.join(',', parts) + '}', value)
    }

    void prometheus(StringBuilder sb) {
        for (Map.Entry<String, Family> e : families.entrySet()) {
            sb.append('# TYPE ').append(e.key).append(' ').append(e.value.type).append('\n')
            for (Map.Entry<String, Number> s : e.value.samples.entrySet()) {
                sb.append(e.key).append(s.key).append(' ').append(s.value.toString()).append('\n')
            }
        }
    }

    /** {@code [nome: valor]}, ou {@code [nome: ['{rótulos}': valor]]} nas métricas com rótulos. */
    Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>()
        for (Map.Entry<String, Family> e : families.entrySet()) {
            Map<String, Number> s = e.value.samples
            m.put(e.key, s.size() == 1 && s.containsKey('') ? (Object) s.get('') : (Object) s)
        }
        m
    }

    private static String escape(String v) {
        v.replace('\\', '\\\\').replace('"', '\\"').replace('\n', '\\n')
    }
}
