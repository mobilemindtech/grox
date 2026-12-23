package org.springframework.security.authentication.event

/**
 * Login pelo formulário aceito, publicado aos beans {@code ApplicationListener} depois que a autenticação foi
 * gravada na sessão (o {@code onInteractiveAuthenticationSuccessEvent} do spring-security-core). O listener roda
 * com o usuário autenticado e a requisição do login em {@code SecurityRequestHolder.request}.
 */
class InteractiveAuthenticationSuccessEvent extends AbstractAuthenticationEvent {
    final Class<?> generatedBy

    InteractiveAuthenticationSuccessEvent(Object authentication, Class<?> generatedBy) {
        super(authentication)
        this.generatedBy = generatedBy
    }
}
