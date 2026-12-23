package org.springframework.security.authentication

import org.springframework.security.core.Authentication

/**
 * Compatibilidade com o {@code UsernamePasswordAuthenticationToken} do Spring Security: no Grox, a autenticação dos
 * eventos de falha de login, com o username digitado em {@code principal} e sem a senha.
 */
class UsernamePasswordAuthenticationToken implements Authentication {

    private static final long serialVersionUID = 1L

    final Object principal
    final Object credentials
    final Collection authorities
    final boolean authenticated
    Object details

    /** Ainda não autenticado. */
    UsernamePasswordAuthenticationToken(Object principal, Object credentials) {
        this.principal = principal
        this.credentials = credentials
        this.authorities = []
        this.authenticated = false
    }

    UsernamePasswordAuthenticationToken(Object principal, Object credentials, Collection authorities) {
        this.principal = principal
        this.credentials = credentials
        this.authorities = authorities ?: []
        this.authenticated = true
    }

    @Override
    boolean isAuthenticated() { authenticated }

    @Override
    String getName() {
        principal instanceof org.springframework.security.core.userdetails.UserDetails ?
                ((org.springframework.security.core.userdetails.UserDetails) principal).username : principal?.toString()
    }
}
