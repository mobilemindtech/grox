package org.springframework.security.authentication.event

import org.springframework.security.core.AuthenticationException

/** Conta ou login bloqueado. */
class AuthenticationFailureLockedEvent extends AbstractAuthenticationFailureEvent {
    AuthenticationFailureLockedEvent(Object authentication, AuthenticationException exception) { super(authentication, exception) }
}
