package org.grox.plugins.console

import groovy.json.JsonOutput
import groovy.util.logging.Slf4j
import org.codehaus.groovy.control.CompilerConfiguration
import org.codehaus.groovy.control.MultipleCompilationErrorsException
import org.codehaus.groovy.control.customizers.ImportCustomizer
import org.codehaus.groovy.runtime.InvokerHelper
import org.grox.core.GroxRuntime
import org.grox.data.Persistence
import org.grox.http.Endpoint
import org.grox.http.GroxRequest
import org.grox.http.GroxResponse
import org.grox.security.Authentication
import org.grox.security.SecurityContextHolder
import org.grox.security.SecurityFilter
import org.grox.http.Html
import org.grox.web.GrailsModule
import org.grox.web.RequestContext
import org.grox.web.WebRequest
import org.slf4j.LoggerFactory

/**
 * Console web (como o plugin console do Grails): executa scripts Groovy dentro da aplicação.
 *
 * <p>Bindings: {@code ctx} (beans por nome), {@code grailsApplication}, {@code config},
 * {@code runtime}, {@code request}, {@code session}, {@code log}, {@code out} e cada service pelo
 * nome. Os pacotes das domain classes e dos artefatos são importados. O script roda com a
 * sessão de dados e a autenticação de quem executa (o tenant é o do usuário).</p>
 *
 * <p>Padrão: ligado só em development; com segurança exige {@code grox.console.access}
 * (padrão ROLE_ADMIN) e CSRF; sem segurança aceita só localhost ({@code Host} e endereço de
 * origem, sem proxy). Em qualquer caso, o {@code /execute} exige {@code Content-Type:
 * application/json} e recusa requisições de outro site ({@code Origin}, {@code Sec-Fetch-Site}):
 * um formulário ou script de outra página não consegue executar código.</p>
 *
 * <p>Segundo fator (TOTP, apps como Google ou Microsoft Authenticator): obrigatório em production
 * ({@code grox.console.twoFactor.required}). O segredo Base32 de cada usuário fica em
 * {@code grox.console.twoFactor.secrets.<usuário>} (ou na variável de ambiente correspondente), com
 * {@code grox.console.twoFactor.secret} como segredo comum. Validado o código, a sessão fica liberada por
 * {@code grox.console.twoFactor.validity} minutos; sem sessão (JWT), cada execução manda o código em
 * {@code X-Console-OTP}. Cada código vale uma vez, e 5 erros em 5 minutos bloqueiam o usuário por 5 minutos.</p>
 */
@Slf4j
class WebConsole implements Endpoint {

    static final int MAX_TEXT = 200_000
    static final String OTP_HEADER = 'X-Console-OTP'
    static final String SESSION_ATTR = 'grox.console.twoFactor'
    static final int MAX_FAILURES = 5
    static final long FAILURE_WINDOW_MS = 5 * 60_000L

    final String path
    final List<String> access
    final boolean localOnly
    final GroxRuntime runtime
    final boolean twoFactorRequired
    final long twoFactorValidityMs
    final String twoFactorIssuer

    /** Último passo TOTP aceito por usuário: um código não vale duas vezes. */
    private final java.util.concurrent.ConcurrentHashMap<String, Long> lastStep = new java.util.concurrent.ConcurrentHashMap<>()
    /** Erros por usuário: [quantidade, início da janela]. */
    private final java.util.concurrent.ConcurrentHashMap<String, long[]> failures = new java.util.concurrent.ConcurrentHashMap<>()

    WebConsole(GroxRuntime runtime) {
        this.runtime = runtime
        def config = runtime.config
        this.path = config.getProperty('grox.console.path', String, '/console')
        Object a = config.get('grox.console.access')
        this.access = a != null ? (a as List)*.toString() : ['ROLE_ADMIN']
        this.localOnly = config.getProperty('grox.console.localOnly', Boolean, true)
        this.twoFactorRequired = config.getProperty('grox.console.twoFactor.required', Boolean,
                runtime.application.environmentName == 'production')
        this.twoFactorValidityMs = config.getProperty('grox.console.twoFactor.validity', Integer, 60) * 60_000L
        this.twoFactorIssuer = config.getProperty('grox.console.twoFactor.issuer', String,
                runtime.application.applicationClass.simpleName)
    }

    private org.grox.security.SecurityFilter getSecurity() {
        runtime.module(org.grox.security.SecurityModule)?.security
    }

    private Object getSpringSecurityService() {
        runtime.module(org.grox.plugins.springsecurity.SpringSecurityModule)?.springSecurityService
    }

    String getName() { 'console' }

    List<String> accessFor(String path) { access }

    boolean handles(String p) {
        p == path || p == path + '/execute' || p == path + '/verify'
    }

    /** Sem segurança ativa, só localhost (a menos de grox.console.localOnly: false). */
    boolean allowedWithoutSecurity(GroxRequest req) {
        !localOnly || isLoopback(req.remoteAddr)
    }

    /** Nome do {@code Host} (sem porta) é localhost: bloqueia DNS rebinding. */
    static boolean isLoopbackHost(String host) {
        if (!host) return false
        String h = host.startsWith('[') ? host.substring(0, host.indexOf(']') + 1) : host.replaceAll(/:\d+$/, '')
        h = h.toLowerCase()
        h in ['localhost', '[::1]'] || h ==~ /127(\.\d{1,3}){3}/
    }

    /**
     * Barreiras contra CSRF e DNS rebinding.
     * @return o motivo da recusa, ou null
     */
    String rejection(GroxRequest req, boolean withSecurity) {
        if (!withSecurity && localOnly) {
            if (req.getHeader('X-Forwarded-For') || req.getHeader('Forwarded')) return 'console sem segurança não aceita requisições via proxy'
            if (!isLoopbackHost(req.getHeader('Host'))) return 'console sem segurança só aceita Host localhost'
        }
        if (req.path == path) return null   // a página pode ser aberta por link; só o /execute executa código
        String contentType = req.getHeader('Content-Type')?.toLowerCase()
        if (!contentType?.startsWith('application/json')) return 'envie Content-Type: application/json'
        String site = req.getHeader('Sec-Fetch-Site')
        if (site != null && site != 'same-origin' && site != 'none') return 'requisição de outro site'
        String origin = req.getHeader('Origin')
        if (origin != null && !sameOrigin(origin, req.hostHeader)) return 'Origin diferente do Host'
        null
    }

    private static boolean sameOrigin(String origin, String host) {
        int i = origin.indexOf('://')
        host != null && i > 0 && origin.substring(i + 3).equalsIgnoreCase(host)
    }

    static boolean isLoopback(String remote) {
        String host = remote?.replaceAll(/^\//, '')?.replaceAll(/:\d+$/, '')
        host in ['127.0.0.1', '0:0:0:0:0:0:0:1', '::1', 'localhost'] || host?.startsWith('127.')
    }

    /** Roda com a requisição, a autenticação e a sessão de dados de quem executa. */
    @Override
    GroxResponse handle(GroxRequest req) {
        def wr = new WebRequest(req, runtime.module(GrailsModule).webContext, null, null, [:])
        def auth = (Authentication) req.getAttribute(SecurityContextHolder.REQUEST_ATTR)
        RequestContext.with(wr) {
            SecurityContextHolder.with(auth) { Persistence.withSessionIfAvailable { handle(req, wr) } }
        }
    }

    GroxResponse handle(GroxRequest req, WebRequest wr) {
        String rejected = rejection(req, security != null)
        if (rejected != null) {
            log.warn("Console: requisição recusada (${rejected}) de ${req.remoteAddr}")
            return json(403, [error: rejected])
        }
        if (req.path == path) {
            if (req.method != 'GET') return status(405)
            return twoFactorRequired && !verifiedSession(req) ? twoFactorPage(req) : page(req)
        }
        if (req.method != 'POST') return status(405)
        if (req.path == path + '/verify') return verify(req)
        if (twoFactorRequired && !verifiedSession(req)) {
            String otp = req.getHeader(OTP_HEADER)
            String erro = otp ? checkCode(userOf(req), otp, req.remoteAddr) : 'segundo fator exigido: valide o código do app autenticador'
            if (erro != null) {
                def r = json(401, [error: erro, twoFactor: true])
                r.setHeader('X-Console-TwoFactor', 'required')
                return r
            }
        }
        Map body
        try {
            body = (Map) req.JSON
        } catch (Exception ignored) {
            body = null
        }
        if (!(body?.code instanceof String)) return json(400, [error: 'envie {"code": "..."}'])
        json(200, execute((String) body.code, body.rollback == true, wr))
    }

    // ------------------------------------------------------------------------------------------------
    // segundo fator (TOTP)
    // ------------------------------------------------------------------------------------------------

    /** Usuário autenticado, ou null (console sem segurança, só localhost). */
    static String userOf(GroxRequest req) {
        ((Authentication) req.getAttribute(SecurityContextHolder.REQUEST_ATTR))?.name
    }

    /** Segredo Base32 do usuário: {@code secrets} (mapa ou variável de ambiente), senão o comum. */
    String secretFor(String user) {
        def config = runtime.config
        String s = null
        if (user) {
            Object map = config.get('grox.console.twoFactor.secrets')
            // a configuração expande chaves com ponto em mapas aninhados: 'ana@x.com' vira ana@x -> com
            Object v = map
            for (String part : user.tokenize('.')) v = v instanceof Map ? ((Map) v).get(part) : null
            if (v instanceof CharSequence) s = v.toString()
            if (!s && !user.contains('.')) s = config.getProperty('grox.console.twoFactor.secrets.' + user, String)
        }
        s ?: config.getProperty('grox.console.twoFactor.secret', String)
    }

    /** A sessão passou pelo segundo fator, com o mesmo usuário, dentro da validade. */
    boolean verifiedSession(GroxRequest req) {
        Object v = req.getSession(false)?.getAttribute(SESSION_ATTR)
        if (!(v instanceof String)) return false
        String txt = (String) v
        int i = txt.lastIndexOf('|')
        if (i < 0) return false
        txt.substring(0, i) == (userOf(req) ?: '') && txt.substring(i + 1).toLong() > System.currentTimeMillis()
    }

    /** @return null se o código vale; senão o motivo */
    String checkCode(String user, String code, String remote) {
        String key = user ?: ''
        String quem = user ?: 'console'
        String secret = secretFor(user)
        if (!secret) return 'segundo fator sem segredo configurado para ' + quem
        long now = System.currentTimeMillis()
        long[] f = failures.get(key)
        if (f != null && now - f[1] < FAILURE_WINDOW_MS && f[0] >= MAX_FAILURES) {
            log.warn("Console: segundo fator bloqueado para ${quem} de ${remote} (muitas tentativas)")
            return 'muitas tentativas: aguarde alguns minutos'
        }
        long step = Totp.matchingStep(secret, code, now)
        boolean fresh = false
        if (step >= 0) {
            lastStep.compute(key, { String k, Long last ->
                if (last == null || step > last) {
                    fresh = true
                    return step
                }
                return last
            } as java.util.function.BiFunction)
        }
        if (!fresh) {
            failures.compute(key, { String k, long[] old ->
                old == null || now - old[1] >= FAILURE_WINDOW_MS ? ([1L, now] as long[]) : ([old[0] + 1, old[1]] as long[])
            } as java.util.function.BiFunction)
            log.warn("Console: código do segundo fator ${step >= 0 ? 'repetido' : 'inválido'} para ${quem} de ${remote}")
            return step >= 0 ? 'código já usado: aguarde o próximo' : 'código inválido'
        }
        failures.remove(key)
        log.info("Console: segundo fator validado para ${quem} de ${remote}")
        null
    }

    /** POST {@code /verify} com {@code {"code": "123456"}}: libera a sessão. */
    private GroxResponse verify(GroxRequest req) {
        if (!twoFactorRequired) return json(200, [ok: true])
        Map body
        try {
            body = (Map) req.JSON
        } catch (Exception ignored) {
            body = null
        }
        if (!(body?.code instanceof String)) return json(400, [error: 'envie {"code": "123456"}'])
        String user = userOf(req)
        String erro = checkCode(user, (String) body.code, req.remoteAddr)
        if (erro != null) return json(401, [error: erro, twoFactor: true])
        long until = System.currentTimeMillis() + twoFactorValidityMs
        req.getSession(true)?.setAttribute(SESSION_ATTR, (user ?: '') + '|' + until)
        json(200, [ok: true])
    }

    private GroxResponse twoFactorPage(GroxRequest req) {
        String user = userOf(req)
        String secret = secretFor(user)
        String cadastro = secret ? '' : cadastro(user)
        String csrf = security?.cfg?.csrfEnabled ? security.csrfToken(req) : ''
        String html = WebConsole.getResourceAsStream('/org/grox/plugins/console/console-2fa.html').getText('UTF-8')
                .replace('@@CSRF@@', Html.escape(csrf))
                .replace('@@HEADER@@', SecurityFilter.CSRF_HEADER)
                .replace('@@VERIFY@@', Html.escape(path + '/verify'))
                .replace('@@APP@@', Html.escape(runtime.application.applicationClass.simpleName))
                .replace('@@USER@@', Html.escape(user ?: 'console'))
                .replace('@@FORM@@', secret ? '' : 'hidden')
                .replace('@@CADASTRO@@', cadastro)
        def resp = new GroxResponse(contentType: 'text/html')
        resp.setHeader('Cache-Control', 'no-store')
        resp.setHeader('Content-Security-Policy', "default-src 'self'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; frame-ancestors 'self'")
        resp.writer.write(html)
        resp.committed = true
        resp
    }

    /**
     * Instruções de cadastro com um segredo novo, gerado a cada abertura: ele só vale depois que alguém o
     * põe na configuração, então mostrá-lo a quem passou da senha não libera nada.
     */
    private String cadastro(String user) {
        String novo = Totp.newSecret()
        String conta = user ?: 'console'
        String issuer = twoFactorIssuer + ' console'
        boolean simples = user && user ==~ /[A-Za-z0-9_]+/
        String env = simples ? 'GROX_CONSOLE_TWOFACTOR_SECRETS_' + user.toUpperCase() : 'GROX_CONSOLE_TWOFACTOR_SECRET'
        String yml = user ? "grox.console.twoFactor.secrets: { '${user}': ${novo} }" : "grox.console.twoFactor.secret: ${novo}"
        String agrupado = novo.replaceAll(/(.{4})/, '$1 ').trim()
        '<section>' +
                '<p>O segundo fator ainda não foi configurado para <b>' + Html.escape(conta) + '</b>.</p><ol>' +
                '<li>No Google Authenticator ou no Microsoft Authenticator, adicione uma conta pela opção de inserir a chave ' +
                'de configuração (baseada em tempo): conta <code>' + Html.escape(issuer) + '</code>, chave ' +
                '<code class="chave">' + Html.escape(agrupado) + '</code>.</li>' +
                '<li>Configure a mesma chave na aplicação e reinicie, pela variável de ambiente<pre>' +
                Html.escape(env + '=' + novo) + '</pre>ou no application.yml<pre>' + Html.escape(yml) + '</pre></li></ol>' +
                '<p class="uri">' + Html.escape(Totp.uri(issuer, conta, novo)) + '</p>' +
                '<p>A chave muda a cada abertura desta página e só vale depois de configurada.</p></section>'
    }

    /** @return result, resultType, output, error, durationMs, rolledBack */
    Map execute(String code, boolean rollback, WebRequest wr) {
        def out = new StringWriter()
        def printer = new PrintWriter(out, true)
        long t0 = System.nanoTime()
        Map<String, Object> response = [:]
        try {
            Closure run = { -> shell(bindings(wr, printer)).evaluate(code, 'Console.groovy') }
            Object result
            if (rollback && Persistence.available) {
                result = Persistence.withTransaction { status ->
                    try {
                        run.call()
                    } finally {
                        status.setRollbackOnly()
                    }
                }
                response.rolledBack = true
            } else {
                result = run.call()
            }
            response.result = truncate(result instanceof CharSequence ? result.toString() : InvokerHelper.inspect(result))
            response.resultType = result?.getClass()?.name
        } catch (MultipleCompilationErrorsException e) {
            response.error = truncate(e.message.replace('Console.groovy: ', 'linha '))
        } catch (Throwable e) {
            response.error = truncate(stackTrace(e))
        }
        printer.flush()
        response.output = truncate(out.toString())
        response.durationMs = (System.nanoTime() - t0).intdiv(1_000_000)
        log.info("console executado por ${wr?.request?.getAttribute('grox.security.authentication')?.name ?: wr?.request?.remoteAddr ?: 'código da aplicação'} " +
                "(${response.durationMs}ms${response.error ? ', com erro' : ''})")
        response
    }

    private GroovyShell shell(Binding binding) {
        def imports = new ImportCustomizer()
        Set<String> packages = ['grails.gorm.multitenancy', 'grails.converters', 'org.grox.data.query'] as Set
        ['Domain', 'Service', 'Controller'].each { type ->
            runtime.application.getArtefacts(type).each { packages << it.packageName }
        }
        imports.addStarImports(packages as String[])
        def config = new CompilerConfiguration()
        config.addCompilationCustomizers(imports)
        new GroovyShell(runtime.application.classLoader, binding, config)
    }

    private Binding bindings(WebRequest wr, PrintWriter out) {
        Map<String, Object> beans = runtime.services.beans
        def grailsApplication = runtime.module(org.grox.web.GrailsModule)?.grailsApplication ?: runtime.application
        def binding = new Binding()
        beans.each { k, v -> binding.setVariable(k, v) }
        // ctx com todos os beans (redisService, resources.groovy, plugins), como o applicationContext do console do Grails
        Map<String, Object> all = runtime.autowirer?.beans ?: beans
        binding.setVariable('ctx', new BeanLookup(all + [grailsApplication: grailsApplication, springSecurityService: springSecurityService]))
        binding.setVariable('grailsApplication', grailsApplication)
        binding.setVariable('config', runtime.config)
        binding.setVariable('runtime', runtime)
        binding.setVariable('request', wr?.request)
        binding.setVariable('session', wr?.getSession(true))
        binding.setVariable('springSecurityService', springSecurityService)
        binding.setVariable('log', LoggerFactory.getLogger('grox.console'))
        binding.setVariable('out', out)
        binding
    }

    /** {@code ctx.usuarioService}, {@code ctx.getBean('usuarioService')}, {@code ctx.beanNames}. */
    static class BeanLookup {
        private final Map<String, Object> beans

        BeanLookup(Map<String, Object> beans) {
            this.beans = beans
        }

        Object getBean(String name) {
            if (!beans.containsKey(name)) throw new IllegalArgumentException("bean inexistente: ${name} (disponíveis: ${beans.keySet().sort()})")
            beans[name]
        }

        Set<String> getBeanNames() {
            new TreeSet<>(beans.keySet())
        }

        Object propertyMissing(String name) {
            getBean(name)
        }
    }

    private static String stackTrace(Throwable e) {
        def sw = new StringWriter()
        e.printStackTrace(new PrintWriter(sw))
        // o que interessa: a mensagem e as linhas do script e da aplicação
        List<String> lines = sw.toString().readLines()
        List<String> kept = [lines[0]] + lines.drop(1).findAll { it.contains('(Console.groovy:') || it.startsWith('Caused by') || !it.trim().startsWith('at ') }.take(30)
        kept.join('\n')
    }

    private static String truncate(String s) {
        s == null ? null : (s.length() > MAX_TEXT ? s.substring(0, MAX_TEXT) + '\n… (truncado)' : s)
    }

    private GroxResponse page(GroxRequest req) {
        String csrf = security?.cfg?.csrfEnabled ? security.csrfToken(req) : ''
        String html = WebConsole.getResourceAsStream('/org/grox/plugins/console/console.html').getText('UTF-8')
                .replace('@@CSRF@@', Html.escape(csrf))
                .replace('@@HEADER@@', SecurityFilter.CSRF_HEADER)
                .replace('@@EXECUTE@@', Html.escape(path + '/execute'))
                .replace('@@APP@@', Html.escape(runtime.application.applicationClass.simpleName))
                .replace('@@BEANS@@', Html.escape(runtime.services.beans.keySet().sort().join(', ')))
                .replace('@@DATA@@', Persistence.available ? 'true' : 'false')
        def resp = new GroxResponse(contentType: 'text/html')
        resp.setHeader('Cache-Control', 'no-store')
        resp.setHeader('Content-Security-Policy', "default-src 'self'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; frame-ancestors 'self'")
        resp.writer.write(html)
        resp.committed = true
        resp
    }

    private static GroxResponse json(int status, Object body) {
        def resp = new GroxResponse(status: status, contentType: 'application/json')
        resp.setHeader('Cache-Control', 'no-store')
        resp.writer.write(JsonOutput.toJson(body))
        resp.committed = true
        resp
    }

    private static GroxResponse status(int code) {
        def r = new GroxResponse()
        r.sendError(code)
        r
    }
}
