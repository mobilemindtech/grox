package org.grox.security

import groovy.transform.CompileStatic

/**
 * Índice das regras do {@code interceptUrlMap} pelo primeiro segmento literal do padrão, para não testar a
 * expressão regular de todas as regras a cada requisição (a app C tem ~288). A semântica continua a da lista: vale
 * a primeira regra, na ordem declarada, que casa. Os candidatos de um caminho são as regras do primeiro segmento
 * dele mais as que não começam por um literal ({@code /**}, {@code /*.css}, {@code /adm*}), já intercaladas na
 * ordem original.
 */
@CompileStatic
class AccessRuleIndex {

    final List<AccessRule> rules
    private final int tamanho
    private final Map<String, int[]> porSegmento = new HashMap<>()
    private final int[] semLiteral

    AccessRuleIndex(List<AccessRule> rules) {
        this.rules = rules
        this.tamanho = rules.size()
        List<Integer> livres = []
        Map<String, List<Integer>> chaves = new LinkedHashMap<>()
        for (int i = 0; i < rules.size(); i++) {
            String literal = firstLiteral(rules.get(i).pattern)
            if (literal == null) {
                livres.add(i)
            } else {
                List<Integer> l = chaves.get(literal)
                if (l == null) chaves.put(literal, l = [])
                l.add(i)
            }
        }
        semLiteral = toArray(livres)
        for (Map.Entry<String, List<Integer>> e : chaves.entrySet()) {
            List<Integer> todos = new ArrayList<Integer>(e.value)
            todos.addAll(livres)
            Collections.sort(todos)
            porSegmento.put(e.key, toArray(todos))
        }
    }

    /** O índice ainda vale para essa lista (a mesma instância, sem regras adicionadas ou removidas). */
    boolean covers(List<AccessRule> list) {
        list.is(rules) && list.size() == tamanho
    }

    /** Primeira regra, na ordem, que casa com o caminho (ou com o {@code alternativo}, se não for null). */
    AccessRule find(String path, String alternativo, String method) {
        int[] a = candidatos(path)
        int[] b = alternativo == null ? a : candidatos(alternativo)
        if (a.is(b)) {
            for (int k : a) {
                AccessRule r = rules.get(k)
                if (r.matches(path, method) || (alternativo != null && r.matches(alternativo, method))) return r
            }
            return null
        }
        // primeiros segmentos diferentes (caminho de um segmento só, /admin.json e /admin): intercala as duas listas na ordem
        int i = 0, j = 0
        while (i < a.length || j < b.length) {
            int k
            if (j >= b.length || (i < a.length && a[i] < b[j])) k = a[i++]
            else if (i >= a.length || b[j] < a[i]) k = b[j++]
            else { k = a[i++]; j++ }
            AccessRule r = rules.get(k)
            if (r.matches(path, method) || r.matches(alternativo, method)) return r
        }
        null
    }

    private int[] candidatos(String path) {
        int[] c = porSegmento.get(firstSegment(path))
        c != null ? c : semLiteral
    }

    /** {@code /admin/x} → {@code admin}; {@code /} → vazio. */
    static String firstSegment(String path) {
        int inicio = path.startsWith('/') ? 1 : 0
        int fim = path.indexOf('/', inicio)
        fim < 0 ? path.substring(inicio) : path.substring(inicio, fim)
    }

    /**
     * Primeiro segmento do padrão quando ele é todo literal ({@code /admin/**} → {@code admin}); null quando tem
     * curinga ({@code /**}, {@code /*.css}, {@code /adm?n}) ou o padrão não começa por {@code /}.
     */
    static String firstLiteral(String pattern) {
        if (!pattern.startsWith('/')) return null
        String seg = firstSegment(pattern)
        seg.indexOf('*') >= 0 || seg.indexOf('?') >= 0 ? null : seg
    }

    private static int[] toArray(List<Integer> l) {
        int[] a = new int[l.size()]
        for (int i = 0; i < a.length; i++) a[i] = l.get(i).intValue()
        a
    }
}
