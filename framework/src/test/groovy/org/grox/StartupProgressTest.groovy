package org.grox

import groovy.json.JsonSlurper
import org.grox.http.GroxRequest
import org.grox.http.GroxResponse
import org.grox.http.RequestDispatcher
import org.grox.management.StartupProgress
import org.grox.management.StartupProgressDispatcher
import org.junit.jupiter.api.Test

import java.util.concurrent.CompletableFuture

/** Progresso da subida sem servidor: estágios, tarefas, falha e o que cada cliente recebe. */
class StartupProgressTest {

    static GroxRequest req(String path, Map<String, String> headers = [:], String query = null) {
        def r = new GroxRequest(method: 'GET', path: path, queryString: query)
        headers.each { k, v -> r.headers.set(k, v) }
        r
    }

    static GroxResponse call(StartupProgressDispatcher d, GroxRequest r) {
        d.dispatch(r).get()
    }

    @Test
    void 'a barra avanca por estagio e por modulo concluido'() {
        def p = new StartupProgress('App', true)
        p.moduleCount = 2
        assert p.percent == 0 && p.stage == StartupProgress.Stage.PREPARING
        p.begin('scan'); p.finished('scan', 5)
        p.begin('gorm.initialize')
        assert p.stage == StartupProgress.Stage.INITIALIZING && p.percent == 8
        p.finished('gorm.initialize', 10)
        assert p.percent == 24 // metade do estágio (8 a 40)
        p.begin('security.initialize'); p.finished('security.initialize', 0)
        assert p.percent == 39 // não chega ao próximo estágio antes de ele começar
        p.begin('grails.bootStrap')
        assert p.stage == StartupProgress.Stage.BOOTSTRAP
        // uma fase de um estágio anterior (um módulo atrasado) não faz a barra voltar
        p.begin('gorm.web')
        assert p.stage == StartupProgress.Stage.BOOTSTRAP
        p.ready()
        assert p.percent == 100 && !p.starting
        // fases de 0 ms não entram na lista
        assert (p.status(true, false).phases as List)*.name == ['scan', 'gorm.initialize']
    }

    @Test
    void 'tarefas reportadas so durante a subida registrada'() {
        StartupProgress.current = null
        StartupProgress.task('sem subida', 3).withCloseable { it.startItem('a') } // não faz nada
        def p = new StartupProgress('App', true)
        StartupProgress.current = p
        try {
            def t = StartupProgress.task('Tabelas', 3)
            t.startItem('a'); t.startItem('b')
            Map s = p.status(true, false)
            assert s.tasks == [[description: 'Tabelas', completed: 1, total: 3, running: true, millis: s.tasks[0].millis, item: 'b']]
            t.close()
            assert p.status(true, false).tasks[0].completed == 2 && !p.status(true, false).tasks[0].running
            grails.boot.StartupTask.start(null, 'Compat', -1).withCloseable { }
            assert (p.status(true, false).tasks as List)*.description == ['Tabelas', 'Compat']
            assert grails.boot.StartupTask.isRecorded(null)
            p.ready()
            assert !grails.boot.StartupTask.isRecorded(null)
        } finally {
            StartupProgress.current = null
        }
    }

    @Test
    void 'a falha vai na pagina so para quem tem o token'() {
        def p = new StartupProgress('App', true)
        def d = new StartupProgressDispatcher(p, '/__grails/startup-progress', '/__grails/startup')
        p.begin('grails.bootStrap')
        p.failed(new IllegalStateException('banco <fora>'))
        assert p.stage == StartupProgress.Stage.FAILED
        p.ready() // não sai de FAILED
        assert p.stage == StartupProgress.Stage.FAILED

        GroxResponse texto = call(d, req('/api/x', [Accept: 'application/json']))
        assert texto.status == 503 && new String(texto.toBytes(), 'UTF-8').contains('a subida falhou')

        Map anonimo = new JsonSlurper().parse(call(d, req('/__grails/startup-progress')).toBytes()) as Map
        assert anonimo.phase == 'FAILED' && !anonimo.containsKey('failure')

        GroxResponse entrada = call(d, req('/x', [:], p.signInQuery()))
        assert entrada.status == 302
        String cookie = entrada.headers.get('Set-Cookie')[0].split(';')[0]
        Map comToken = new JsonSlurper().parse(call(d, req('/__grails/startup-progress', [Cookie: "outro=1; $cookie"])).toBytes()) as Map
        assert comToken.failedPhase == 'BOOTSTRAP'
        assert comToken.failure.type == 'java.lang.IllegalStateException' && comToken.failure.message == 'banco <fora>'

        // o JSON embutido na página não fecha a tag <script>
        String html = new String(call(d, req('/', [Accept: 'text/html', Cookie: cookie])).toBytes(), 'UTF-8')
        assert html.contains('banco \\u003cfora>') && !html.contains('banco <fora>')
    }

    @Test
    void 'depois de pronta repassa tudo menos o status e o relatorio'() {
        def p = new StartupProgress('App', false)
        def d = new StartupProgressDispatcher(p, '/__grails/startup-progress', null)
        RequestDispatcher app = { GroxRequest r -> CompletableFuture.completedFuture(new GroxResponse(status: 204)) } as RequestDispatcher
        d.open(app)
        p.ready()
        assert call(d, req('/qualquer')).status == 204
        // relatório desligado: o caminho vai para a aplicação
        assert call(d, req('/__grails/startup')).status == 204
        assert new String(call(d, req('/__grails/startup-progress')).toBytes(), 'UTF-8') == '{"phase":"READY"}'
        // sem showDetails não há login por token
        assert call(d, req('/__grails/startup-progress', [:], p.signInQuery())).status == 200
    }
}
