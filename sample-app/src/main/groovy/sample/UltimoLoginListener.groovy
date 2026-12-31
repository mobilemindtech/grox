package sample

import grails.plugin.springsecurity.web.SecurityRequestHolder
import org.springframework.context.ApplicationListener
import org.springframework.security.authentication.event.InteractiveAuthenticationSuccessEvent
import org.springframework.security.core.context.SecurityContextHolder

/** Recebe o InteractiveAuthenticationSuccessEvent de cada login por formulário (como os listeners de login do app C). */
class UltimoLoginListener implements ApplicationListener<InteractiveAuthenticationSuccessEvent> {
    volatile String username
    /** Usuário do contexto de segurança durante o evento. */
    volatile String autenticado
    /** Caminho da requisição do login, por SecurityRequestHolder. */
    volatile String caminho
    /** {@code request.getSession()} durante o evento é a sessão do login. */
    volatile boolean comSessao

    @Override
    void onApplicationEvent(InteractiveAuthenticationSuccessEvent event) {
        username = event.authentication.name
        autenticado = SecurityContextHolder.context.authentication?.name
        caminho = SecurityRequestHolder.request?.requestURI
        comSessao = SecurityRequestHolder.request?.getSession() != null
    }
}
