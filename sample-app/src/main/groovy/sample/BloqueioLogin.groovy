package sample

import grails.plugin.springsecurity.userdetails.DefaultPreAuthenticationChecks
import grails.plugin.springsecurity.userdetails.GrailsUser
import grails.plugin.springsecurity.web.SecurityRequestHolder
import org.springframework.context.ApplicationListener
import org.springframework.security.authentication.LockedException
import org.springframework.security.authentication.event.AbstractAuthenticationEvent
import org.springframework.security.core.userdetails.UserDetails

/** Bloqueio de login da própria app (como no app C): recusa os usuários bloqueados antes de conferir a senha. */
class BloqueioLogin extends DefaultPreAuthenticationChecks {
    final Set<Object> bloqueados = Collections.synchronizedSet(new HashSet())

    @Override
    void check(UserDetails user) {
        super.check(user)
        if (user instanceof GrailsUser && bloqueados.contains(user.id)) {
            throw new LockedException(messages.getMessage('nao.existe', 'bloqueado'))
        }
    }
}

/** Todo login com senha, aceito ou recusado, com o caminho da requisição. */
class TentativasLogin implements ApplicationListener<AbstractAuthenticationEvent> {
    final List<Map> eventos = Collections.synchronizedList([])

    @Override
    void onApplicationEvent(AbstractAuthenticationEvent e) {
        eventos << [tipo: e.getClass().simpleName, usuario: e.authentication.name, autenticado: e.authentication.authenticated,
                    erro: e.hasProperty('exception') ? e['exception'].getClass().simpleName : null,
                    caminho: SecurityRequestHolder.request?.requestURI]
    }
}
