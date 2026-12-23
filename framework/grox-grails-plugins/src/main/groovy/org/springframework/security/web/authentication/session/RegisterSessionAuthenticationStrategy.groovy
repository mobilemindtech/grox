package org.springframework.security.web.authentication.session

/** Aceito como configuração: no Grox o {@code sessionRegistry} vê as sessões autenticadas sem registro explícito. */
class RegisterSessionAuthenticationStrategy implements SessionAuthenticationStrategy {
    final Object sessionRegistry

    RegisterSessionAuthenticationStrategy(Object sessionRegistry) { this.sessionRegistry = sessionRegistry }
}
