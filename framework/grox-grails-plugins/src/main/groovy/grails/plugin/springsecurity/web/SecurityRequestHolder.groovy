package grails.plugin.springsecurity.web

import org.grox.web.RequestContext

/**
 * Compatibilidade com o {@code SecurityRequestHolder} do spring-security-core: requisição e resposta correntes. No
 * listener do login ({@code InteractiveAuthenticationSuccessEvent}), que roda antes das rotas, a requisição do login.
 */
class SecurityRequestHolder {

    /** A requisição do login, nos listeners de autenticação. */
    static final ScopedValue<Object> LOGIN_REQUEST = ScopedValue.newInstance()

    static Object getRequest() {
        Object r = RequestContext.currentOrNull()?.request
        r != null ? r : (LOGIN_REQUEST.bound ? LOGIN_REQUEST.get() : null)
    }

    static Object getResponse() { RequestContext.currentOrNull()?.response }
}
