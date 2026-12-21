package org.grox.management

import groovy.transform.CompileStatic
import org.grox.http.GroxRequest
import org.grox.http.GroxResponse
import org.grox.http.RequestDispatcher

import java.nio.charset.StandardCharsets
import java.util.concurrent.CompletableFuture

/**
 * Entrada do Netty com o progresso da subida ligado. Enquanto a aplicação sobe (o servidor abre a porta logo no
 * começo), responde 503 a tudo: a página de progresso para um navegador e texto para os demais, com
 * {@code Retry-After}. Quando a subida termina ({@link #open}), repassa as requisições à aplicação e passa a atender
 * só o próprio status e o relatório da subida ({@code grails.startup.progress.endpoint.path}).
 *
 * <p>Tudo aqui é em memória e curto: responde no próprio event loop.
 */
@CompileStatic
class StartupProgressDispatcher implements RequestDispatcher {

    static final String CONTENT_SECURITY_POLICY = "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; " +
            "connect-src 'self'; img-src data:; base-uri 'none'; form-action 'none'; frame-ancestors 'none'"
    /** Quanto um cliente recusado durante a subida deve esperar antes de tentar de novo. */
    static final String RETRY_AFTER_SECONDS = '5'
    private static final String TEMPLATE = loadTemplate()

    final StartupProgress progress
    final String statusPath
    /** Caminho do relatório, ou null se o relatório estiver desligado. */
    final String reportPath
    private volatile RequestDispatcher target

    StartupProgressDispatcher(StartupProgress progress, String statusPath, String reportPath) {
        this.progress = progress
        this.statusPath = statusPath
        this.reportPath = reportPath
    }

    /** A subida terminou: as requisições passam a ir para a aplicação. */
    void open(RequestDispatcher app) {
        target = app
    }

    @Override
    CompletableFuture<GroxResponse> dispatch(GroxRequest req) {
        RequestDispatcher app = target
        String path = req.path
        boolean status = path == statusPath
        boolean report = reportPath != null && path == reportPath
        if (app != null && !status && !report) return app.dispatch(req)
        CompletableFuture.completedFuture(respond(req, app != null, status, report))
    }

    private GroxResponse respond(GroxRequest req, boolean ready, boolean status, boolean report) {
        def resp = new GroxResponse()
        if ((!ready || report) && signIn(req, resp)) return resp
        boolean details = progress.showsDetails(cookies(req))
        boolean signInForDetails = progress.signInRequired && !details
        if (status) {
            // a página que ainda consulta depois de pronta só fica sabendo disso
            String body = ready ? '{"phase":"READY"}' : progress.json(details, signInForDetails)
            resp.setHeader(StartupProgress.PHASE_HEADER, ready ? 'READY' : progress.stage.name())
            send(resp, 200, 'application/json', body)
            if (!ready) progress.polled(details)
        } else if (report && wantsJson(req)) {
            send(resp, 200, 'application/json', progress.json(details, signInForDetails))
        } else if (report && ready) {
            pageHeaders(resp)
            send(resp, 200, 'text/html', page('report', details, signInForDetails))
        } else {
            resp.setHeader(StartupProgress.PHASE_HEADER, progress.stage.name())
            resp.setHeader('Retry-After', RETRY_AFTER_SECONDS)
            String accept = req.getHeader('Accept')
            if (pageLoad(req) || accept?.contains('text/html')) {
                pageHeaders(resp)
                send(resp, 503, 'text/html', req.method == 'HEAD' ? '' : page('progress', details, signInForDetails))
            } else {
                String text = progress.stage == StartupProgress.Stage.FAILED ?
                        "${progress.application}: a subida falhou (${progress.failure})\n" :
                        "${progress.application} está subindo (${progress.percent}%: ${progress.stage.label})\n"
                send(resp, 503, 'text/plain', text)
            }
        }
        resp
    }

    /** GET com o token na query: grava o cookie e volta ao mesmo endereço sem o token. */
    private boolean signIn(GroxRequest req, GroxResponse resp) {
        if (req.method != 'GET' && req.method != 'HEAD') return false
        String to = progress.signInRedirect(req.path, req.queryString)
        if (to == null) return false
        resp.status = 302
        resp.setHeader('Cache-Control', 'no-store')
        resp.setHeader('Referrer-Policy', 'no-referrer')
        resp.setHeader('Set-Cookie', progress.signInCookie())
        resp.setHeader('Location', to)
        resp.body = new byte[0]
        resp.committed = true
        true
    }

    private static List<String> cookies(GroxRequest req) {
        List<String> list = req.headers.get('Cookie')
        list ?: Collections.<String> emptyList()
    }

    /** Carga de página de um navegador (não um fetch nem um cliente de API). */
    static boolean pageLoad(GroxRequest req) {
        String mode = req.getHeader('Sec-Fetch-Mode')
        if (mode != null) return mode == 'navigate' && req.getHeader('Sec-Fetch-Dest') == 'document'
        req.getHeader('Upgrade-Insecure-Requests') == '1'
    }

    static boolean wantsJson(GroxRequest req) {
        if (req.queryString && req.queryString.split('&').toList().contains('format=json')) return true
        String accept = req.getHeader('Accept')
        accept != null && accept.contains('application/json') && !accept.contains('text/html')
    }

    private String page(String mode, boolean details, boolean signInForDetails) {
        // o JSON vai dentro de um <script>: sem "<" literal, nada fecha a tag
        String data = progress.json(details, signInForDetails).replace('<', '\\u003c')
        TEMPLATE.replace('{{TITLE}}', html((mode == 'report' ? 'Subida de ' : 'Subindo ') + progress.application))
                .replace('{{MODE}}', mode)
                .replace('{{STATUS_PATH}}', html(statusPath))
                .replace('{{DATA}}', data)
    }

    private static String html(String s) {
        s.replace('&', '&amp;').replace('<', '&lt;').replace('>', '&gt;').replace('"', '&quot;')
    }

    private static void pageHeaders(GroxResponse resp) {
        resp.setHeader('Content-Security-Policy', CONTENT_SECURITY_POLICY)
        resp.setHeader('Referrer-Policy', 'no-referrer')
    }

    private static void send(GroxResponse resp, int status, String contentType, String body) {
        resp.status = status
        resp.contentType = contentType + ';charset=utf-8'
        resp.setHeader('Cache-Control', 'no-store')
        resp.setHeader('X-Content-Type-Options', 'nosniff')
        resp.body = body.getBytes(StandardCharsets.UTF_8)
        resp.committed = true
    }

    private static String loadTemplate() {
        InputStream in = StartupProgressDispatcher.getResourceAsStream('startup-progress.html')
        if (in == null) throw new IllegalStateException('startup-progress.html não encontrado')
        in.withCloseable { it.getText('UTF-8') }
    }
}
