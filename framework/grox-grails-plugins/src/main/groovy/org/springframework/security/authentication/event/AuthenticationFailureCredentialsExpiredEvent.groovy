package org.springframework.security.authentication.event

import org.springframework.security.core.AuthenticationException

/** Senha expirada. */
class AuthenticationFailureCredentialsExpiredEvent extends AbstractAuthenticationFailureEvent {
    AuthenticationFailureCredentialsExpiredEvent(Object authentication, AuthenticationException exception) { super(authentication, exception) }
}
