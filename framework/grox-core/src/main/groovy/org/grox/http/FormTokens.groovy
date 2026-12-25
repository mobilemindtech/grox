package org.grox.http

/**
 * Tokens de uso único dos formulários ({@code <g:form useToken="true">} e {@code withForm} nos controllers), contra
 * o envio duplicado, como o {@code SynchronizerTokensHolder} do Grails. Ficam na sessão, com o caminho da página que
 * gerou o formulário.
 */
@groovy.transform.CompileStatic
class FormTokens {

    static final String TOKEN_PARAM = 'SYNCHRONIZER_TOKEN'
    static final String URI_PARAM = 'SYNCHRONIZER_URI'
    static final String ATTRIBUTE = 'SYNCHRONIZER_TOKENS_HOLDER'
    /** Formulários pendentes por sessão: cada exibição gera um token, e os mais antigos saem. */
    static final int MAX = 100

    static String create(GroxSession session, String uri) {
        String token = UUID.randomUUID().toString()
        synchronized (session) {
            Map<String, String> tokens = tokens(session)
            tokens.put(token, uri)
            while (tokens.size() > MAX) tokens.remove(tokens.keySet().iterator().next())
            session.setAttribute(ATTRIBUTE, tokens)
        }
        token
    }

    /** Confere e gasta o token: a segunda chamada com o mesmo token devolve false. */
    static boolean consume(GroxSession session, String token, String uri) {
        if (session == null || !token || !uri) return false
        synchronized (session) {
            Map<String, String> tokens = tokens(session)
            if (tokens.get(token) != uri) return false
            tokens.remove(token)
            session.setAttribute(ATTRIBUTE, tokens)
        }
        true
    }

    /** Cópia: o valor guardado na sessão não é alterado (outra requisição pode estar gravando-o no repositório). */
    private static Map<String, String> tokens(GroxSession session) {
        Object atual = session.getAttribute(ATTRIBUTE)
        atual instanceof Map ? new LinkedHashMap<String, String>((Map<String, String>) atual) : new LinkedHashMap<String, String>()
    }
}
