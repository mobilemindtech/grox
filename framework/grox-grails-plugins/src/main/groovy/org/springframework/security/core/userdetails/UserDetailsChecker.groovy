package org.springframework.security.core.userdetails

/** Compatibilidade com o {@code UserDetailsChecker} do Spring Security: lança uma exceção para recusar a conta. */
interface UserDetailsChecker {
    void check(UserDetails toCheck)
}
