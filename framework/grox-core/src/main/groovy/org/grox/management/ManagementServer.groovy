package org.grox.management

import groovy.transform.CompileStatic
import groovy.util.logging.Slf4j
import org.grox.http.GroxRequest
import org.grox.http.GroxResponse
import org.grox.http.NettyServer
import org.grox.http.RequestDispatcher

import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Porta própria dos endpoints de operação ({@code grox.management.port}), para a rede interna: atende só o
 * {@code basePath} do {@link Management}, sem autenticação, sessão nem métricas das próprias coletas. Com ela, a
 * porta da aplicação responde 404 em {@code /metrics} e {@code /prometheus}.
 */
@Slf4j
@CompileStatic
class ManagementServer implements RequestDispatcher, AutoCloseable {

    /** O da geração atual: a recarga em desenvolvimento troca, e a porta continua aberta. */
    volatile Management management
    private final NettyServer server
    private final ExecutorService blocking = Executors.newVirtualThreadPerTaskExecutor()

    ManagementServer(String host, int port, Management management) {
        this.management = management
        server = new NettyServer(host, port, 64 * 1024, 1, this)
        server.maxConnections = 100
    }

    ManagementServer start() {
        try {
            server.start()
        } catch (Throwable e) {
            // a porta ocupada não pode deixar as threads do Netty segurando a JVM
            close()
            throw e
        }
        this
    }

    int getPort() { server.port }

    @Override
    CompletableFuture<GroxResponse> dispatch(GroxRequest req) {
        Management m = management
        if (req.method != 'GET' && req.method != 'HEAD') return CompletableFuture.completedFuture(empty(405))
        if (!m.handles(req.path)) return CompletableFuture.completedFuture(empty(404))
        // fora do event loop: o health consulta o banco e o Redis
        CompletableFuture.supplyAsync(() -> m.respond(req), blocking).exceptionally((Throwable e) -> {
            log.error("Erro processando ${req} na porta de gestão", e)
            empty(500)
        })
    }

    private static GroxResponse empty(int status) {
        def r = new GroxResponse()
        r.status = status
        r.committed = true
        r
    }

    @Override
    void close() {
        server.close()
        blocking.shutdown()
    }
}
