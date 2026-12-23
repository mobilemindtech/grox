package org.springframework.security.authentication.event

import org.springframework.context.ApplicationEvent

/** Compatibilidade com os eventos de autenticação do Spring Security: {@code source} é a autenticação. */
abstract class AbstractAuthenticationEvent extends ApplicationEvent {
    AbstractAuthenticationEvent(Object authentication) { super(authentication) }

    Object getAuthentication() { source }
}
