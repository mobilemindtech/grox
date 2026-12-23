package org.springframework.security.authentication

/**
 * Compatibilidade com o {@code ProviderManager} (bean {@code authenticationManager}), como configuração: o
 * {@code authenticationEventPublisher} dele recebe o resultado de cada login com senha.
 */
class ProviderManager {
    final List providers
    /** Sem ele não há eventos de falha/sucesso, como no Spring Security. */
    AuthenticationEventPublisher authenticationEventPublisher

    ProviderManager(List providers) { this.providers = providers ?: [] }

    ProviderManager(Object... providers) { this.providers = providers as List }
}
