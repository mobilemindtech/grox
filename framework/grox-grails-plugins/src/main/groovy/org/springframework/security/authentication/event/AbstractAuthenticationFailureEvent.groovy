package org.springframework.security.authentication.event

import org.springframework.security.core.AuthenticationException

/** Login com senha recusado: {@code exception} diz o motivo e {@code authentication.principal} é o username digitado. */
abstract class AbstractAuthenticationFailureEvent extends AbstractAuthenticationEvent {
    final AuthenticationException exception

    AbstractAuthenticationFailureEvent(Object authentication, AuthenticationException exception) {
        super(authentication)
        this.exception = exception
    }
}
