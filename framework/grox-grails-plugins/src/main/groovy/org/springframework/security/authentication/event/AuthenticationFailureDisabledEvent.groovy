package org.springframework.security.authentication.event

import org.springframework.security.core.AuthenticationException

/** Conta desativada. */
class AuthenticationFailureDisabledEvent extends AbstractAuthenticationFailureEvent {
    AuthenticationFailureDisabledEvent(Object authentication, AuthenticationException exception) { super(authentication, exception) }
}
