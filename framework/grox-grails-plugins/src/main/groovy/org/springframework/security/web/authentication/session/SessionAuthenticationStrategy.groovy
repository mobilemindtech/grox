package org.springframework.security.web.authentication.session

/**
 * Compatibilidade com o {@code SessionAuthenticationStrategy} do Spring Security, só como configuração
 * (resources.groovy): o Grox troca o id da sessão no login e registra as sessões autenticadas sem estratégias.
 */
interface SessionAuthenticationStrategy {
}
