package org.springframework.security.authentication

import org.springframework.security.core.Authentication
import org.springframework.security.core.AuthenticationException

/** Compatibilidade com o {@code AuthenticationEventPublisher} do Spring Security ({@code ProviderManager}). */
interface AuthenticationEventPublisher {
    void publishAuthenticationSuccess(Authentication authentication)

    void publishAuthenticationFailure(AuthenticationException exception, Authentication authentication)
}
