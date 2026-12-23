package org.springframework.security.authentication.event

/** Login aceito (formulário). */
class AuthenticationSuccessEvent extends AbstractAuthenticationEvent {
    AuthenticationSuccessEvent(Object authentication) { super(authentication) }
}
