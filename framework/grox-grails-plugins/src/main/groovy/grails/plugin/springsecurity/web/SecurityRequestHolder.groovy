package grails.plugin.springsecurity.web

import org.grox.security.SecurityFilter
import org.grox.web.RequestContext

/**
 * Compatibilidade com o {@code SecurityRequestHolder} do spring-security-core: requisição e resposta correntes. No
 * login (listeners, {@code userDetailsService} e {@code preAuthenticationChecks}), que roda antes das rotas, a requisição
 * do login.
 */
class SecurityRequestHolder {

    static Object getRequest() {
        Object r = RequestContext.currentOrNull()?.request
        r != null ? r : (SecurityFilter.LOGIN_REQUEST.bound ? SecurityFilter.LOGIN_REQUEST.get() : null)
    }

    static Object getResponse() { RequestContext.currentOrNull()?.response }
}
