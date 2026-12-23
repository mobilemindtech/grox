package org.springframework.security.authentication.dao

import org.springframework.security.core.userdetails.UserDetailsChecker
import org.springframework.security.core.userdetails.UserDetailsPasswordService
import org.springframework.security.core.userdetails.UserDetailsService
import org.springframework.security.crypto.password.PasswordEncoder

/**
 * Compatibilidade com o {@code DaoAuthenticationProvider}: declarado no {@code doWithSpring}/resources.groovy
 * só como configuração. O Grox usa o {@code passwordEncoder}, o {@code userDetailsPasswordService} e o
 * {@code preAuthenticationChecks} dele.
 */
class DaoAuthenticationProvider {
    UserDetailsService userDetailsService
    PasswordEncoder passwordEncoder
    UserDetailsPasswordService userDetailsPasswordService
    /** Checagem da conta antes de conferir a senha, em todo login com senha. */
    UserDetailsChecker preAuthenticationChecks

    DaoAuthenticationProvider() {}

    DaoAuthenticationProvider(UserDetailsService userDetailsService) { this.userDetailsService = userDetailsService }
}
