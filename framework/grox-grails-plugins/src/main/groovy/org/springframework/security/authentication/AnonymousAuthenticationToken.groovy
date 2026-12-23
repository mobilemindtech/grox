package org.springframework.security.authentication

/**
 * Compatibilidade com o {@code AnonymousAuthenticationToken} do Spring Security, para {@code instanceof}: no Grox
 * uma requisição sem login não tem autenticação ({@code SecurityContextHolder.context.authentication} é null).
 */
class AnonymousAuthenticationToken implements org.springframework.security.core.Authentication {
    final String key
    final Object principal
    final Collection authorities

    AnonymousAuthenticationToken(String key, Object principal, Collection authorities) {
        this.key = key
        this.principal = principal
        this.authorities = authorities
    }

    String getName() { principal?.toString() }

    Object getCredentials() { '' }

    Object getDetails() { null }

    boolean isAuthenticated() { true }
}
