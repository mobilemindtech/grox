package org.springframework.security.authentication.event

import org.springframework.security.core.AuthenticationException

/** Usuário inexistente ou senha errada. */
class AuthenticationFailureBadCredentialsEvent extends AbstractAuthenticationFailureEvent {
    AuthenticationFailureBadCredentialsEvent(Object authentication, AuthenticationException exception) { super(authentication, exception) }
}
