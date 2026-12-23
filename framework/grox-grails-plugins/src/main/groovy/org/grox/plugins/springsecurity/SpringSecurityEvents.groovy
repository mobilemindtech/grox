package org.grox.plugins.springsecurity

import grails.plugin.springsecurity.SpringSecurityUtils
import grails.plugin.springsecurity.rest.RestTokenCreationEvent
import grails.plugin.springsecurity.rest.token.AccessToken
import grails.plugin.springsecurity.userdetails.GrailsUser
import grails.core.GrailsApplication
import org.grox.http.GroxSession
import org.grox.security.GroxUser
import org.grox.security.SecurityListener
import org.springframework.security.authentication.AccountExpiredException
import org.springframework.security.authentication.AuthenticationEventPublisher
import org.springframework.security.authentication.CredentialsExpiredException
import org.springframework.security.authentication.DisabledException
import org.springframework.security.authentication.LockedException
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.AuthenticationException
import org.springframework.security.core.userdetails.UserDetails
import org.springframework.security.core.userdetails.UserDetailsChecker
import org.springframework.security.web.WebAttributes

/**
 * Como o spring-security-core e o rest: a exceção do login recusado e o username na sessão (para o
 * LoginController/authfail da app) e o {@code RestTokenCreationEvent} aos {@code ApplicationListener}.
 */
class SpringSecurityEvents implements SecurityListener {

    /** Null sem o módulo Grails (sem eventos no mainContext). */
    final GrailsApplication application

    SpringSecurityEvents(GrailsApplication application) {
        this.application = application
    }

    /** {@code DaoAuthenticationProvider.preAuthenticationChecks} da app, ou null. */
    volatile UserDetailsChecker preAuthenticationChecks
    /** {@code ProviderManager.authenticationEventPublisher} da app, ou null (sem eventos de falha/sucesso). */
    volatile AuthenticationEventPublisher eventPublisher

    @Override
    String preAuthenticate(GroxUser user) {
        UserDetailsChecker checks = preAuthenticationChecks
        if (checks == null) return null
        // o UserDetails do userDetailsService da app (com as propriedades dela); de outra fonte, um GrailsUser
        UserDetails details = user.details instanceof UserDetails ? (UserDetails) user.details :
                (UserDetails) SpringSecurityExtensions.asType(user, GrailsUser)
        try {
            checks.check(details)
            null
        } catch (AuthenticationException e) {
            errorCode(e)
        }
    }

    @Override
    void attempted(String username, org.grox.security.Authentication auth, String error) {
        AuthenticationEventPublisher publisher = eventPublisher
        if (publisher == null) return
        if (auth != null) publisher.publishAuthenticationSuccess(auth)
        else publisher.publishAuthenticationFailure((AuthenticationException) exception(error), new UsernamePasswordAuthenticationToken(username, null))
    }

    @Override
    void loginFailed(GroxSession session, String error, String username) {
        session.setAttribute(WebAttributes.AUTHENTICATION_EXCEPTION, exception(error))
        session.setAttribute(SpringSecurityUtils.SPRING_SECURITY_LAST_USERNAME_KEY, username)
    }

    @Override
    void loginSucceeded(GroxSession session) {
        session.removeAttribute(WebAttributes.AUTHENTICATION_EXCEPTION)
    }

    /**
     * {@code InteractiveAuthenticationSuccessEvent} aos {@code ApplicationListener}, como o filtro de login do Spring
     * Security; a requisição do login fica em {@code SecurityRequestHolder.request}.
     */
    @Override
    void authenticated(GroxSession session, org.grox.security.Authentication auth, org.grox.http.GroxRequest request) {
        def main = application?.mainContext
        if (main == null) return
        org.grox.core.Scoped.where(org.grox.security.SecurityFilter.LOGIN_REQUEST, request, { ->
            main.publishEvent(new org.springframework.security.authentication.event.InteractiveAuthenticationSuccessEvent(auth, SpringSecurityEvents))
        })
    }

    @Override
    void tokenIssued(GroxUser user, String accessToken, String refreshToken, Integer expiration) {
        def main = application?.mainContext
        if (main == null) return
        main.publishEvent(new RestTokenCreationEvent(new AccessToken(accessToken: accessToken, refreshToken: refreshToken,
                expiration: expiration, principal: user)))
    }

    /** O inverso de {@link #exception}. */
    static String errorCode(AuthenticationException e) {
        if (e instanceof LockedException) return 'springSecurity.errors.login.locked'
        if (e instanceof DisabledException) return 'springSecurity.errors.login.disabled'
        if (e instanceof AccountExpiredException) return 'springSecurity.errors.login.expired'
        if (e instanceof CredentialsExpiredException) return 'springSecurity.errors.login.passwordExpired'
        'springSecurity.errors.login.fail'
    }

    static RuntimeException exception(String error) {
        switch (error) {
            case 'springSecurity.errors.login.disabled': return new org.springframework.security.authentication.DisabledException(error)
            case 'springSecurity.errors.login.locked': return new org.springframework.security.authentication.LockedException(error)
            // bloqueio por senhas erradas: o LoginController da app trata como conta bloqueada, como no Grails
            case 'springSecurity.errors.login.throttled': return new org.springframework.security.authentication.LockedException(error)
            case 'springSecurity.errors.login.expired': return new org.springframework.security.authentication.AccountExpiredException(error)
            case 'springSecurity.errors.login.passwordExpired': return new org.springframework.security.authentication.CredentialsExpiredException(error)
            default: return new org.springframework.security.authentication.BadCredentialsException(error ?: 'springSecurity.errors.login.fail')
        }
    }
}
