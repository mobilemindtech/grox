package org.springframework.security.authentication.event

import org.springframework.security.core.AuthenticationException

/** Conta expirada. */
class AuthenticationFailureExpiredEvent extends AbstractAuthenticationFailureEvent {
    AuthenticationFailureExpiredEvent(Object authentication, AuthenticationException exception) { super(authentication, exception) }
}
