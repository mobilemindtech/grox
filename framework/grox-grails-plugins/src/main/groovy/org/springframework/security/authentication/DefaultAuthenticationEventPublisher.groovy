package org.springframework.security.authentication

import org.springframework.context.ApplicationEventPublisher
import org.springframework.security.authentication.event.*
import org.springframework.security.core.Authentication
import org.springframework.security.core.AuthenticationException

/**
 * Compatibilidade com o {@code DefaultAuthenticationEventPublisher} do Spring Security: publica o resultado de cada
 * login com senha aos beans {@code ApplicationListener}. Ligado em {@code ProviderManager.authenticationEventPublisher}.
 */
class DefaultAuthenticationEventPublisher implements AuthenticationEventPublisher {

    /** Preenchido pelo Grox com o {@code mainContext}. */
    ApplicationEventPublisher applicationEventPublisher

    DefaultAuthenticationEventPublisher() {}

    DefaultAuthenticationEventPublisher(ApplicationEventPublisher applicationEventPublisher) {
        this.applicationEventPublisher = applicationEventPublisher
    }

    @Override
    void publishAuthenticationSuccess(Authentication authentication) {
        applicationEventPublisher?.publishEvent(new AuthenticationSuccessEvent(authentication))
    }

    @Override
    void publishAuthenticationFailure(AuthenticationException exception, Authentication authentication) {
        AbstractAuthenticationFailureEvent event = failure(exception, authentication)
        if (event != null) applicationEventPublisher?.publishEvent(event)
    }

    private static AbstractAuthenticationFailureEvent failure(AuthenticationException e, Authentication a) {
        if (e instanceof BadCredentialsException) return new AuthenticationFailureBadCredentialsEvent(a, e)
        if (e instanceof LockedException) return new AuthenticationFailureLockedEvent(a, e)
        if (e instanceof DisabledException) return new AuthenticationFailureDisabledEvent(a, e)
        if (e instanceof AccountExpiredException) return new AuthenticationFailureExpiredEvent(a, e)
        if (e instanceof CredentialsExpiredException) return new AuthenticationFailureCredentialsExpiredEvent(a, e)
        null
    }
}
