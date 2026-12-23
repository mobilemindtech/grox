package sample

import grails.boot.config.GrailsAutoConfiguration
import org.grox.GroxApp
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.core.Ordered
import org.springframework.security.authentication.DefaultAuthenticationEventPublisher
import org.springframework.security.authentication.ProviderManager
import org.springframework.security.authentication.dao.DaoAuthenticationProvider

class Application extends GrailsAutoConfiguration {
    static void main(String[] args) {
        GroxApp.run(Application, args)
    }

    /** Beans da aplicação, como no Grails: depois dos plugins e antes do resources.groovy. */
    @Override
    Closure doWithSpring() { { ->
        primeira(Etiqueta) {
            texto = 'a'
            proxima = ref('segunda')     // declarada abaixo: resolvida no fim do bloco
        }
        segunda(Etiqueta) { bean ->
            bean.scope = 'singleton'
            texto = 'b'
        }
        terceira(Etiqueta, segunda.texto + 'c')   // nome de bean já definido, sem ref(), como no DSL do Spring
        ultimoToken(UltimoTokenListener)          // ApplicationListener<RestTokenCreationEvent>
        ultimoLogin(UltimoLoginListener)          // ApplicationListener<InteractiveAuthenticationSuccessEvent>
        // login com senha: checagem antes da senha e eventos de falha/sucesso, como no Spring Security
        bloqueioLogin(BloqueioLogin)
        tentativasLogin(TentativasLogin)          // ApplicationListener<AbstractAuthenticationEvent>
        loginEventPublisher(DefaultAuthenticationEventPublisher)
        daoAuthenticationProvider(DaoAuthenticationProvider) { preAuthenticationChecks = ref('bloqueioLogin') }
        authenticationManager(ProviderManager, [ref('daoAuthenticationProvider')]) {
            authenticationEventPublisher = ref('loginEventPublisher')
        }
        // filtros de servlet em /tarefa/*: rodam na ordem de order, com o filtro como bean interno
        filtroB(FilterRegistrationBean) {
            filter = bean(CabecalhoFilter) { nome = 'b' }
            urlPatterns = ['/tarefa/*']
        }
        filtroA(FilterRegistrationBean) {
            filter = bean(CabecalhoFilter) { nome = 'a' }
            urlPatterns = ['/tarefa/*']
            order = Ordered.HIGHEST_PRECEDENCE
        }
    } }
}
