package sample

import org.grox.GroxApp
import org.grox.core.GroxRuntime
import org.junit.jupiter.api.Test

/** {@code grox.management.port}: métricas sem autenticação só na porta de gestão. */
class PortaGestaoTest {

    @Test
    void 'metricas so na porta de gestao, sem login'() {
        System.setProperty('grails.env', 'test')
        System.setProperty('grox.management.port', '0')
        GroxRuntime app = null
        int porta
        try {
            app = GroxApp.run(Application)
            porta = app.managementServer.port
            assert porta != app.port
            def interna = new TestClient("http://localhost:${porta}")
            def publica = new TestClient("http://localhost:${app.port}")

            publica.send('GET', '/api/usuarios')
            long total = TestClient.parse(interna.send('GET', '/actuator/metrics')).http.total
            def prom = interna.send('GET', '/actuator/prometheus')
            assert prom.status() == 200 && prom.body().contains('grox_jvm_heap_max_bytes')
            // a coleta não conta como requisição da aplicação
            assert TestClient.parse(interna.send('GET', '/actuator/metrics')).http.total == total
            assert TestClient.parse(interna.send('GET', '/actuator/health')).status == 'UP'

            // a porta de gestão não atende a aplicação
            assert interna.send('GET', '/').status() == 404
            assert interna.send('GET', '/login/auth').status() == 404
            assert interna.send('GET', '/actuatorx').status() == 404
            assert interna.send('POST', '/actuator/metrics', [a: 1]).status() == 405

            // na porta da aplicação: health e info continuam, as métricas não, nem para o admin
            assert publica.send('GET', '/actuator/health').status() == 200
            assert publica.send('GET', '/actuator/info').status() == 200
            assert publica.send('GET', '/actuator/prometheus', null, [Accept: 'application/json']).status() == 401
            def admin = new TestClient("http://localhost:${app.port}").withToken('admin', 'admin')
            assert admin.send('GET', '/actuator/metrics').status() == 404
            assert admin.send('GET', '/actuator/prometheus').status() == 404
        } finally {
            System.clearProperty('grox.management.port')
            app?.close()
        }
        // o desligamento fecha as duas portas
        try {
            new Socket('127.0.0.1', porta).close()
            assert false, 'a porta de gestão continuou aberta'
        } catch (ConnectException ignored) { }
    }
}
