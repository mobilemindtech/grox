package sample

import org.grox.GroxApp
import org.grox.core.GroxRuntime
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test


/** Health, métricas, JWT refresh/logout e GSPs pré-compiladas. */
class OperacaoTest {

    static GroxRuntime app
    static String base

    @BeforeAll
    static void start() {
        System.setProperty('grails.env', 'test')
        app = GroxApp.run(Application)
        base = "http://localhost:${app.port}"
    }

    @AfterAll
    static void stop() {
        app?.close()
    }

    @Test
    void 'health e info publicos, metrics e prometheus so para admin'() {
        def anon = new TestClient(base)
        def health = anon.send('GET', '/actuator/health')
        assert health.status() == 200
        assert TestClient.parse(health) == [status: 'UP', checks: [db: [status: 'UP']]]
        assert TestClient.parse(anon.send('GET', '/actuator/info')).groovy == GroovySystem.version
        assert anon.send('GET', '/actuator/metrics', null, [Accept: 'application/json']).status() == 401
        assert new TestClient(base).withToken('maria', 'maria').send('GET', '/actuator/metrics').status() == 403

        def admin = new TestClient(base).withToken('admin', 'admin')
        admin.send('GET', '/api/usuarios')
        def metrics = TestClient.parse(admin.send('GET', '/actuator/metrics'))
        assert metrics.http.total > 0 && metrics.http.status['2xx'] > 0
        assert metrics.routes['usuario.index'].count >= 1
        assert metrics.jvm.heapMaxMb > 0
        String prom = admin.send('GET', '/actuator/prometheus').body()
        assert prom.contains('grox_route_requests_total{route="usuario.index"}') && prom.contains('# TYPE grox_http_requests_active gauge')
        // JVM, pool de conexões e jobs, lidos na coleta
        ['grox_jvm_heap_max_bytes', 'grox_jvm_nonheap_used_bytes{pool="Metaspace"}', 'grox_jvm_gc_collections_total{gc=', 'grox_process_cpu_seconds_total',
         'grox_db_connections_max', 'grox_db_connections_waiting', 'grox_job_runs_total{job="ResumoJob",trigger="resumoDiario"}'].each { assert prom.contains('\n' + it) }
        assert metrics.extra.grox_db_connections_max > 0
    }

    @Test
    void 'jobs como no plugin quartz: GrailsJobClass e bean com o nome completo, injetado'() {
        def ga = app.grailsApplication
        def jobs = ga.getArtefacts(grails.plugins.quartz.JobArtefactHandler.TYPE) as List<grails.plugins.quartz.GrailsJobClass>
        assert jobs*.shortName == ['ResumoJob']
        def job = jobs[0]
        assert job instanceof grails.plugins.quartz.DefaultGrailsJobClass && job.fullName == 'sample.ResumoJob'
        assert !job.concurrent && job.sessionRequired && job.group == 'GRAILS_JOBS' && job.enabled
        assert job.triggers.keySet() as List == ['resumoDiario']
        assert job.triggers.resumoDiario.triggerAttributes.cronExpression == '0 0 3 * * ?'
        def bean = ga.mainContext.getBean(job.fullName)
        assert bean.usuarioService != null
        bean.execute()
        assert bean.ultimoTotal >= 0
    }

    @Test
    void 'JWT refresh e logout com revogacao'() {
        def c = new TestClient(base)
        def login = TestClient.parse(c.send('POST', '/api/login', [username: 'maria', password: 'maria']))
        assert login.refresh_token
        // RestTokenCreationEvent entregue ao ApplicationListener da app, com o token emitido
        def listener = app.grailsApplication.mainContext.getBean('ultimoToken')
        assert listener.username == 'maria' && listener.accessToken == login.access_token && listener.autenticado == 'maria'
        def refreshed = c.send('POST', '/oauth/access_token', [grant_type: 'refresh_token', refresh_token: login.refresh_token])
        assert refreshed.status() == 200
        String novo = TestClient.parse(refreshed).access_token
        assert novo && novo != login.access_token
        // refresh token não serve como access token
        c.bearer = login.refresh_token
        assert c.send('GET', '/api/usuarios').status() == 401
        c.bearer = novo
        assert c.send('GET', '/api/usuarios').status() == 200
        assert c.send('POST', '/api/logout', [refresh_token: login.refresh_token]).status() == 200
        assert c.send('GET', '/api/usuarios').status() == 401
        c.bearer = null
        assert c.send('POST', '/oauth/access_token', [grant_type: 'refresh_token', refresh_token: login.refresh_token]).status() == 403
        assert c.send('POST', '/oauth/access_token', [grant_type: 'password']).status() == 400

        // logout só com o Bearer também revoga o refresh token que gerou o access token
        def outro = TestClient.parse(c.send('POST', '/api/login', [username: 'maria', password: 'maria']))
        def d = new TestClient(base)
        d.bearer = outro.access_token
        assert d.send('POST', '/api/logout').status() == 200
        d.bearer = null
        assert d.send('POST', '/oauth/access_token', [grant_type: 'refresh_token', refresh_token: outro.refresh_token]).status() == 403
        // e o access token obtido pelo refresh também leva o vínculo
        def terceiro = TestClient.parse(c.send('POST', '/api/login', [username: 'maria', password: 'maria']))
        String renovado = TestClient.parse(c.send('POST', '/oauth/access_token', [grant_type: 'refresh_token', refresh_token: terceiro.refresh_token])).access_token
        d.bearer = renovado
        assert d.send('POST', '/api/logout').status() == 200
        d.bearer = null
        assert d.send('POST', '/oauth/access_token', [grant_type: 'refresh_token', refresh_token: terceiro.refresh_token]).status() == 403
    }

    @Test
    void 'views vem das GSPs pre-compiladas no build'() {
        def page = app.views.engine.find('/home/index')
        assert page.type.name == 'gsp_home_index' && page.source.file == null
        assert new TestClient(base).page('/').body().contains('Bem-vindo ao Grox')
    }

    @Test
    void 'TagLib da aplicacao e um bean com o nome completo da classe, usavel fora de uma requisicao'() {
        def fmt = app.grailsApplication.mainContext.getBean('sample.FormatacaoTagLib')
        assert fmt.idade(valor: null).toString() == '—'
    }

    @Test
    void 'InteractiveAuthenticationSuccessEvent no login por formulario'() {
        new TestClient(base).loggedIn('joao', 'joao')
        def listener = app.grailsApplication.mainContext.getBean('ultimoLogin')
        assert listener.username == 'joao' && listener.autenticado == 'joao' && listener.caminho == '/login/authenticate'
        assert listener.comSessao   // request.getSession() já é a sessão do login
    }

    @Test
    void 'preAuthenticationChecks e eventos de falha e sucesso em todo login com senha'() {
        def ctx = app.grailsApplication.mainContext
        def bloqueio = ctx.getBean('bloqueioLogin'), eventos = ctx.getBean('tentativasLogin').eventos
        def basic = { String u, String p -> [Authorization: 'Basic ' + "$u:$p".toString().bytes.encodeBase64()] }
        def c = new TestClient(base)
        def id = sample.auth.User.withNewSession { sample.auth.User.findByUsername('joao').id }

        eventos.clear()
        assert c.send('POST', '/api/login', [username: 'joao', password: 'errada']).status() == 401
        assert c.send('POST', '/api/login', [username: 'nao-existe', password: 'x']).status() == 401
        assert c.send('GET', '/api/usuarios', null, basic('joao', 'errada')).status() == 401
        assert eventos*.tipo == ['AuthenticationFailureBadCredentialsEvent'] * 3
        assert eventos*.usuario == ['joao', 'nao-existe', 'joao'] && !eventos*.autenticado.any()
        assert eventos*.caminho == ['/api/login', '/api/login', '/api/usuarios']

        bloqueio.bloqueados << id
        try {
            eventos.clear()
            // nem com a senha certa; o motivo é o da checagem, sem conferir a senha
            def recusado = c.send('POST', '/api/login', [username: 'joao', password: 'joao'])
            assert recusado.status() == 401 && TestClient.parse(recusado).code == 'springSecurity.errors.login.locked'
            assert c.send('GET', '/api/usuarios', null, basic('joao', 'joao')).status() == 401
            assert eventos*.tipo == ['AuthenticationFailureLockedEvent'] * 2 && eventos*.erro == ['LockedException'] * 2
        } finally {
            bloqueio.bloqueados.clear()
        }

        eventos.clear()
        assert c.send('POST', '/api/login', [username: 'joao', password: 'joao']).status() == 200
        new TestClient(base).loggedIn('joao', 'joao')
        assert eventos.findAll { it.tipo == 'AuthenticationSuccessEvent' && it.autenticado }*.caminho == ['/api/login', '/login/authenticate']
    }

    @Test
    void 'filtros de servlet do FilterRegistrationBean na ordem e so nas URLs deles'() {
        def c = new TestClient(base).loggedIn('admin', 'admin')
        def r = c.page('/tarefa/index')
        assert r.status() == 200
        assert r.headers().firstValue('X-Filtros').orElse(null) == 'a,b'
        // o filtro que não chama chain.doFilter encerra a requisição com a resposta dele
        def barrado = c.page('/tarefa/index?barrar=a')
        assert barrado.status() == 403 && barrado.body() == 'barrado por a'
        assert barrado.headers().firstValue('X-Filtros').orElse(null) == 'a'
        assert !c.page('/').headers().firstValue('X-Filtros').present
    }
}
