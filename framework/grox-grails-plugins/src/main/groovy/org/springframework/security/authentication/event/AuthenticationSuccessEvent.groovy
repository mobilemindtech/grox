package org.springframework.security.authentication.event

/** Login com senha aceito (formulário, REST ou Basic), com {@code ProviderManager.authenticationEventPublisher}. */
class AuthenticationSuccessEvent extends AbstractAuthenticationEvent {
    AuthenticationSuccessEvent(Object authentication) { super(authentication) }
}
