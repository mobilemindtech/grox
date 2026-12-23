package org.springframework.security.web.authentication.session

/** Aceito como configuração (lista de estratégias): ver {@link SessionAuthenticationStrategy}. */
class CompositeSessionAuthenticationStrategy implements SessionAuthenticationStrategy {
    final List<Object> delegateStrategies

    CompositeSessionAuthenticationStrategy(List<Object> delegateStrategies) { this.delegateStrategies = delegateStrategies }
}
