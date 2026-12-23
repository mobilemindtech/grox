package grails.plugin.springsecurity.userdetails

import org.springframework.context.MessageSource
import org.springframework.context.support.MessageSourceAccessor
import org.springframework.security.authentication.AccountExpiredException
import org.springframework.security.authentication.DisabledException
import org.springframework.security.authentication.LockedException
import org.springframework.security.core.userdetails.UserDetails
import org.springframework.security.core.userdetails.UserDetailsChecker

/**
 * Compatibilidade com o {@code DefaultPreAuthenticationChecks} do spring-security-core: conta bloqueada, desativada ou
 * expirada, antes de conferir a senha. Estendido pela app e ligado em
 * {@code DaoAuthenticationProvider.preAuthenticationChecks}; sem isso, o Grox checa a conta depois da senha.
 */
class DefaultPreAuthenticationChecks implements UserDetailsChecker {

    protected MessageSourceAccessor messages = new MessageSourceAccessor(null)

    void setMessageSource(MessageSource source) { messages = new MessageSourceAccessor(source) }

    @Override
    void check(UserDetails user) {
        if (!user.accountNonLocked) throw new LockedException(message('locked', 'User account is locked'))
        if (!user.enabled) throw new DisabledException(message('disabled', 'User is disabled'))
        if (!user.accountNonExpired) throw new AccountExpiredException(message('expired', 'User account has expired'))
    }

    private String message(String code, String defaultMessage) {
        messages.getMessage("AbstractUserDetailsAuthenticationProvider.$code".toString(), defaultMessage)
    }
}
