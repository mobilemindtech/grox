package sample

import groovy.json.JsonSlurper
import org.grox.GroxApp
import org.grox.core.GroxRuntime
import org.grox.management.StartupProgress
import org.grox.management.StartupProgressDispatcher
import org.junit.jupiter.api.Test

import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * Página de progresso e relatório da subida ({@code grails.startup.progress.*}, do Grails 8.1). Classe própria: sobe e
 * fecha a aplicação numa porta fixa, com o BootStrap segurado ({@code sample.bootstrap.pausaMs}) para a página ser
 * vista no meio da subida.
 */
class ProgressoSubidaTest {

    static final Map<String, String> PROPS = [
            'grails.env'                                : 'test',
            'grails.startup.progress.enabled'           : 'true',
            'grails.startup.progress.showDetails'       : 'true',
            'grails.startup.progress.endpoint.enabled'  : 'true',
            'sample.bootstrap.pausaMs'                  : '2500']

    /** Resposta HTTP crua: status, cabeçalhos (nome em minúsculas) e corpo. */
    static Map get(int port, String path, Map<String, String> headers = [:]) {
        def url = new URI("http://localhost:${port}${path}").toURL()
        HttpURLConnection c = (HttpURLConnection) url.openConnection()
        c.instanceFollowRedirects = false
        headers.each { k, v -> c.setRequestProperty(k, v) }
        int status = c.responseCode
        String body = (status >= 400 ? c.errorStream : c.inputStream)?.getText('UTF-8') ?: ''
        Map<String, String> h = c.headerFields.findAll { k, v -> k }.collectEntries { k, v -> [k.toLowerCase(), v.join(', ')] }
        [status: status, headers: h, body: body]
    }

    static int freePort() {
        new ServerSocket(0).withCloseable { it.localPort }
    }

    @Test
    void 'a porta responde com o progresso durante a subida e o relatorio depois'() {
        int port = freePort()
        PROPS.each { k, v -> System.setProperty(k, v) }
        System.setProperty('server.port', port as String)
        GroxRuntime app = null
        try {
            CompletableFuture<GroxRuntime> subida = CompletableFuture.supplyAsync { GroxApp.run(Application) }

            // a porta abre logo no começo, antes do BootStrap
            Map r = null
            long limite = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < limite) {
                try {
                    r = get(port, '/usuario/index')
                    break
                } catch (IOException ignored) {
                    Thread.sleep(50)
                }
            }
            assert r?.status == 503
            assert r.headers['retry-after'] == '5' && r.headers['grails-startup-phase']
            assert r.body.contains('está subindo')

            // um navegador recebe a página (503, com CSP), um cliente de API recebe texto
            // (o HttpURLConnection descarta os Sec-Fetch-*: a detecção da navegação é conferida à parte)
            Map pagina = get(port, '/', ['Accept': 'text/html,application/xhtml+xml'])
            assert pagina.status == 503 && pagina.headers['content-type'].startsWith('text/html')
            assert pagina.headers['content-security-policy'].contains("default-src 'none'")
            assert pagina.body.contains('/__grails/startup-progress')

            // sem o token: só a barra
            Map anonimo = new JsonSlurper().parseText(get(port, '/__grails/startup-progress').body) as Map
            assert anonimo.signInForDetails == true && anonimo.showDetails == false
            assert !anonimo.containsKey('phases') && !anonimo.containsKey('tasks')

            // com o token do log: redirect que grava o cookie e tira o token do endereço
            String query = StartupProgress.current.signInQuery()
            Map entrada = get(port, "/?a=1&${query}")
            assert entrada.status == 302 && entrada.headers['location'] == '/?a=1'
            String cookie = entrada.headers['set-cookie']
            assert cookie.contains('HttpOnly') && cookie.contains('SameSite=Strict')
            Map h = ['Cookie': cookie.split(';')[0]]
            assert get(port, '/?grailsStartupToken=errado').status == 503

            // com o cookie: fases e tarefas; espera o BootStrap (a pausa do teste aparece como tarefa)
            Map status = null
            limite = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < limite) {
                status = new JsonSlurper().parseText(get(port, '/__grails/startup-progress', h).body) as Map
                if (status.phase == 'READY' || (status.tasks as List)?.any { it.description == 'Pausa do teste' && it.running }) break
                Thread.sleep(50)
            }
            assert status.phase == 'BOOTSTRAP' && status.showDetails == true
            assert status.progress >= 80 && status.progress < 100
            assert (status.phases as List).any { it.name == 'scan' }
            Map usuarios = (status.tasks as List).find { it.description == 'Usuários de exemplo' } as Map
            assert usuarios.completed == 4 && usuarios.total == 4 && !usuarios.running

            app = subida.get(60, TimeUnit.SECONDS)
            assert app.port == port

            // pronta: a aplicação atende, e a página que ainda consulta recebe READY
            assert get(port, '/login/auth').status == 200
            Map pronto = get(port, '/__grails/startup-progress')
            assert pronto.status == 200 && pronto.body == '{"phase":"READY"}'

            // relatório: página e JSON; os detalhes só com o cookie
            Map rel = new JsonSlurper().parseText(get(port, '/__grails/startup', h + ['Accept': 'application/json']).body) as Map
            assert rel.phase == 'READY' && rel.progress == 100 && rel.jvmUptimeMillis > 0
            assert (rel.phases as List)*.name.containsAll(['scan', 'services e beans'])
            assert (rel.tasks as List).any { it.description == 'Pausa do teste' && it.millis >= 2000 }
            Map relAnonimo = new JsonSlurper().parseText(get(port, '/__grails/startup?format=json').body) as Map
            assert relAnonimo.phase == 'READY' && !relAnonimo.containsKey('phases')
            Map relPagina = get(port, '/__grails/startup', h)
            assert relPagina.status == 200 && relPagina.body.contains('Subida de Application')
        } finally {
            (PROPS.keySet() + 'server.port').each { System.clearProperty(it) }
            app?.close()
        }
    }

    @Test
    void 'so uma navegacao do navegador conta como carga de pagina'() {
        def req = { Map<String, String> h -> def r = new org.grox.http.GroxRequest(method: 'GET', path: '/'); h.each { k, v -> r.headers.set(k, v) }; r }
        assert StartupProgressDispatcher.pageLoad(req(['Sec-Fetch-Mode': 'navigate', 'Sec-Fetch-Dest': 'document']))
        assert !StartupProgressDispatcher.pageLoad(req(['Sec-Fetch-Mode': 'cors', 'Sec-Fetch-Dest': 'empty']))
        assert !StartupProgressDispatcher.pageLoad(req(['Sec-Fetch-Mode': 'navigate', 'Sec-Fetch-Dest': 'iframe']))
        assert StartupProgressDispatcher.pageLoad(req(['Upgrade-Insecure-Requests': '1']))
        assert !StartupProgressDispatcher.pageLoad(req([:]))
    }

    @Test
    void 'sem a pagina a porta so abre quando a aplicacao esta pronta'() {
        System.setProperty('grails.env', 'test')
        GroxRuntime app = GroxApp.run(Application)
        try {
            // em test (porta aleatória) não há página nem relatório: nada fica na frente da aplicação
            assert app.progress == null
            Map r = get(app.port, '/__grails/startup')
            assert r.status == 302 && r.headers['location'] == '/login/auth' && !r.headers['grails-startup-phase']
        } finally {
            System.clearProperty('grails.env')
            app.close()
        }
    }
}
