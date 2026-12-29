package org.grox.core

import groovy.util.logging.Slf4j
import org.grox.core.reload.Handoff
import org.grox.http.NettyServer
import org.grox.http.RequestDispatcher
import org.grox.management.Management
import org.grox.management.ManagementServer
import org.grox.management.StartupProgress
import org.grox.management.StartupProgressDispatcher
import org.grox.i18n.MessageSource
import org.grox.i18n.SpringMessageSource
import org.grox.service.ServiceRegistry

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Sobe a aplicação: descobre artefatos e módulos ({@link GroxModule}), cria os services, chama os
 * módulos em cada fase (GORM, segurança, views, Grails, plugins), executa a injeção e inicia o Netty.
 * O que é de cada módulo fica no módulo: {@code runtime.module(GormModule).datastore}. Por
 * compatibilidade, as propriedades públicas dos módulos também são lidas direto no runtime
 * ({@code runtime.datastore}, {@code runtime.webContext}).
 */
@Slf4j
class GroxRuntime implements AutoCloseable {

    final GroxApplication application
    final String[] args
    ServiceRegistry services
    Autowirer autowirer
    MessageSource messages
    /** Módulos na ordem de subida. */
    List<GroxModule> modules = []
    /**
     * Beans que recebem injeção, {@code @PostConstruct} e registro de listeners, além dos services
     * (os do {@code resources.groovy} e do {@code doWithSpring}).
     */
    final List<Object> managedBeans = []
    /** Valores padrão que um módulo oferece a outro (ex.: o resolver de tenant da segurança). */
    final Map<String, Object> defaults = [:]
    RequestDispatcher dispatcher
    NettyServer server
    /** A porta de gestão ({@code grox.management.port}), ou null se ela for a da aplicação. */
    ManagementServer managementServer
    private final AtomicBoolean closed = new AtomicBoolean()
    /** Fechada para a próxima geração assumir ({@link #closeForReload}). */
    private final AtomicBoolean retired = new AtomicBoolean()

    /** Recarga em desenvolvimento: o que esta geração herda da anterior (null fora dela). */
    final Handoff handoff

    GroxRuntime(Class<?> applicationClass, String[] args) {
        this(applicationClass, args, null)
    }

    GroxRuntime(Class<?> applicationClass, String[] args, Handoff handoff) {
        this.application = new GroxApplication(applicationClass)
        this.args = args
        this.handoff = handoff
    }

    Config getConfig() {
        application.config
    }

    int getPort() {
        server.port
    }

    /** O módulo do tipo pedido, ou null se não estiver no classpath. */
    public <T extends GroxModule> T module(Class<T> type) {
        (T) modules.find { type.isInstance(it) }
    }

    /** Propriedades dos módulos lidas no runtime ({@code runtime.datastore}, {@code runtime.views}). */
    Object propertyMissing(String name) {
        for (GroxModule m : modules) {
            if (!(name in MODULE_BASE_PROPERTIES) && m.metaClass.hasProperty(m, name)) return m.getProperty(name)
        }
        throw new MissingPropertyException(name, GroxRuntime)
    }

    private static final Set<String> MODULE_BASE_PROPERTIES = ['runtime', 'order', 'name', 'config', 'artefactTypes', 'class', 'metaClass'] as Set

    /** Módulos do classpath ({@code META-INF/services/org.grox.core.GroxModule}), um por classe, por ordem. */
    static List<GroxModule> loadModules(ClassLoader loader) {
        Map<String, GroxModule> found = [:]
        for (GroxModule m : ServiceLoader.load(GroxModule, loader)) found.putIfAbsent(m.getClass().name, m)
        found.values().sort { GroxModule m -> m.order }
    }

    GroxRuntime start() {
        long t0 = System.nanoTime()
        StartupProgressDispatcher gate = startupGate()
        try {
            doStart(t0, gate)
        } catch (Throwable e) {
            if (!handoff?.previous) {
                managementServer?.close()
                managementServer = null
            }
            if (gate != null) {
                gate.progress.failed(e)
                // a página de progresso mostra a falha a quem a acompanha antes de o servidor fechar
                gate.progress.awaitFailureSeen(5000)
                if (!handoff?.previous) {
                    server?.close()
                    server = null
                }
            }
            throw e
        }
        this
    }

    private void doStart(long t0, StartupProgressDispatcher gate) {
        modules = loadModules(application.classLoader)
        modules.each { it.runtime = this }
        if (gate != null) gate.progress.moduleCount = modules.size()
        phase('scan') { application.scan([GroxApplication.SERVICE] + modules.collectMany { it.artefactTypes }) }
        modules.each { it.prepare() }
        log.debug("Módulos: ${modules*.name.join(', ')}")
        modules.each { m -> phase("${m.name}.initialize") { m.initialize() } }

        long tBeans = System.nanoTime()
        progress?.begin('services e beans')
        services = new ServiceRegistry()
        application.getArtefacts('Service').each { services.register(it) }
        messages = new MessageSource(application.classLoader, 'messages',
                Locale.forLanguageTag(config.getProperty('grox.i18n.defaultLocale', String, Locale.default.toLanguageTag())))
        Map<String, Object> beans = [groxApplication: (Object) application, groxRuntime: this,
                                     messageSource: new SpringMessageSource(messages)]
        modules.each { it.contributeBeans(beans) }
        beans.putAll(services.beans)
        modules.each { it.contributeApplicationBeans(beans) }
        autowirer = new Autowirer(beans, config)
        DependencyCheck.Mode check = DependencyCheck.modeOf(config, development)
        if (check != DependencyCheck.Mode.OFF) autowirer.check = new DependencyCheck(check, application.scanPackages())
        services.targets.values().each { autowirer.autowire(it) }
        managedBeans.each { autowirer.autowire(it) }
        modules.each { it.beansReady(beans) }
        // @PostConstruct depois de todos os beans injetados, como no Spring
        (services.targets.values() + managedBeans).each { Autowirer.postConstruct(it) }
        modules.each { it.contextReady() }
        phase('services e beans', tBeans)

        modules.each { m -> phase("${m.name}.web") { m.configureWeb() } }
        modules.each { m -> phase("${m.name}.aguardando") { m.awaitReady() } }
        modules.each { m -> phase("${m.name}.bootStrap") { m.bootStrap() } }
        modules.each { m -> phase("${m.name}.started") { m.started() } }
        autowirer.check?.finish()
        startupPhases.removeAll { k, v -> v == 0L }

        dispatcher = modules.findResult { it.createDispatcher() }
        if (dispatcher == null) throw new IllegalStateException('Nenhum módulo atende as requisições (createDispatcher)')
        RequestDispatcher app = handoff ? handoff.entry : dispatcher
        openManagementPort()
        if (handoff?.previous) {
            server = handoff.previous.server // o DevReloader troca a entrada depois
        } else if (server == null) {
            server = newServer(gate ?: app).start()
        }
        if (gate != null) {
            gate.open(app)
            gate.progress.ready()
        }
        if (!handoff) Runtime.runtime.addShutdownHook(Thread.ofPlatform().unstarted { close() })

        long ms = (System.nanoTime() - t0).intdiv(1_000_000)
        if (Env.defaulted) {
            log.info("Ambiente ${application.environmentName} por padrão (defina GRAILS_ENV ou -Dgrails.env para outro)")
        }
        List<String> summary = modules.collect { it.summary() }.findAll()
        summary << "${services.beans.size()} services, ${services.actorCount} services-ator".toString()
        log.info("Grox iniciado em ${ms}ms: http://localhost:${port} (ambiente: ${application.environmentName}, ${summary.join(', ')})")
        log.info("Subida por fase (ms): ${startupPhases.collect { k, v -> "$k=$v" }.join(', ')}; " +
                "JVM até aqui: ${java.lang.management.ManagementFactory.runtimeMXBean.uptime}ms")
        if (!handoff) {
            AotCache.Status aot = AotCache.current()
            if (aot.refused) log.warn("AOT cache: ${aot.text}") else log.info("AOT cache: ${aot.text}")
        }
        if (gate?.reportPath) {
            log.info("Relatório da subida: http://localhost:${port}${gate.reportPath}?${gate.progress.signInQuery()}")
        }
    }

    /**
     * {@code grox.management.port}: health, info, metrics e prometheus numa porta só da rede interna. No treino do AOT
     * cache a porta é livre, como a da aplicação, para não disputar com uma app no ar.
     */
    private void openManagementPort() {
        Management management = module(org.grox.http.HttpModule)?.management
        Integer port = config.getProperty('grox.management.port', Integer)
        if (management == null || port == null || (port != 0 && port == config.getProperty('server.port', Integer, 8080))) return
        management.separatePort = true
        ManagementServer previous = handoff?.previous?.managementServer
        if (previous != null) {
            previous.management = management
            managementServer = previous
            return
        }
        managementServer = new ManagementServer(
                config.getProperty('grox.management.address', String, config.getProperty('server.address', String, '0.0.0.0')),
                Boolean.getBoolean('grox.aot.training') ? 0 : port, management).start()
        log.info("Gestão (health, métricas) na porta ${managementServer.port}, sem autenticação: não a publique")
    }

    private NettyServer newServer(RequestDispatcher entry) {
        def s = new NettyServer(
                config.getProperty('server.address', String, '0.0.0.0'),
                config.getProperty('server.port', Integer, 8080),
                config.getProperty('grox.http.maxContentLength', Integer, 10 * 1024 * 1024),
                config.getProperty('grox.http.workerThreads', Integer, 0),
                entry)
        s.requestTimeoutSeconds = config.getProperty('grox.http.requestTimeout', Integer, 30)
        s.idleTimeoutSeconds = config.getProperty('grox.http.idleTimeout', Integer, 60)
        s.maxConnections = config.getProperty('grox.http.maxConnections', Integer, 10_000)
        s.maxPipelined = config.getProperty('grox.http.maxPipelined', Integer, 16)
        s.maxFormFields = config.getProperty('grox.http.maxFormFields', Integer, org.grox.http.NettyHttpHandler.DEFAULT_MAX_FORM_FIELDS)
        s
    }

    /** O progresso da subida desta geração (null se nem a página nem o relatório estiverem ligados). */
    StartupProgress progress

    /**
     * Progresso da subida ({@code grails.startup.progress.*}, as chaves do Grails 8.1). Com a página ligada (padrão em
     * development, com porta fixa), o servidor abre a porta já aqui e responde com o progresso até a subida terminar;
     * com só o relatório, ele fica na frente da aplicação para atender {@code /__grails/startup}. Nas recargas o
     * servidor é o da primeira geração: não há página de novo.
     */
    private StartupProgressDispatcher startupGate() {
        if (handoff?.previous) return null
        boolean dev = development
        int requestedPort = config.getProperty('server.port', Integer, 8080)
        boolean page = config.getProperty('grails.startup.progress.enabled', Boolean, dev) && requestedPort > 0
        boolean report = config.getProperty('grails.startup.progress.endpoint.enabled', Boolean, dev)
        if (!page && !report) return null
        progress = new StartupProgress(application.applicationClass.simpleName,
                config.getProperty('grails.startup.progress.showDetails', Boolean, dev))
        StartupProgress.current = progress
        def gate = new StartupProgressDispatcher(progress,
                config.getProperty('grails.startup.progress.statusPath', String, '/__grails/startup-progress'),
                report ? config.getProperty('grails.startup.progress.endpoint.path', String, '/__grails/startup') : null)
        if (page) {
            server = newServer(gate).start()
            progress.usePort(server.port)
            String url = "http://localhost:${server.port}/?${progress.signInQuery()}"
            log.info("Progresso da subida: ${url}")
            if (config.getProperty('grails.startup.progress.openBrowser', Boolean, false)) {
                openBrowser(url, config.getProperty('grails.startup.progress.browserCommand', String))
            }
        }
        gate
    }

    /** Abre o navegador na página de progresso (já com o token), sem esperar o comando. */
    static void openBrowser(String url, String command) {
        List<String> cmd
        String os = System.getProperty('os.name', '').toLowerCase()
        if (command) cmd = command.trim().split(/\s+/).toList()
        else if (os.contains('mac')) cmd = ['open']
        else if (os.contains('win')) cmd = ['rundll32', 'url.dll,FileProtocolHandler']
        else cmd = ['xdg-open']
        try {
            new ProcessBuilder(cmd + [url]).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        } catch (IOException e) {
            log.warn("Não foi possível abrir o navegador com ${cmd.join(' ')}: ${e.message}")
        }
    }

    /** Tempos de cada fase da subida (ms), no log e em {@code groxRuntime.startupPhases}; as de 0 ms saem. */
    final Map<String, Long> startupPhases = [:]

    void phase(String name, Closure body) {
        long t = System.nanoTime()
        progress?.begin(name)
        body.call()
        phase(name, t)
    }

    void phase(String name, long since) {
        long ms = (System.nanoTime() - since).intdiv(1_000_000) as Long
        startupPhases[name] = ms
        progress?.finished(name, ms)
    }

    /** Classe presente no classpath da aplicação (plugin opcional). */
    boolean classPresent(String name) {
        try {
            Class.forName(name, false, application.classLoader)
            true
        } catch (ClassNotFoundException | LinkageError ignored) {
            false
        }
    }

    boolean isDevelopment() {
        application.development
    }

    /** Diretório de fontes usado com reload em desenvolvimento (null se não existir ou reload desligado). */
    File devDirectory(String key, String defaultPath) {
        List<File> dirs = devDirectories(key, defaultPath)
        dirs ? dirs.first() : null
    }

    /**
     * Os diretórios de fontes da chave, separados por {@code File.pathSeparator}, em ordem de prioridade (o primeiro
     * ganha), só os que existem. O {@code run} do build paralelo passa os das raízes externas ({@code grox { source }}).
     */
    List<File> devDirectories(String key, String defaultPath) {
        if (!config.getProperty('grox.gsp.reload', Boolean, development)) return []
        config.getProperty(key, String, defaultPath).split(java.util.regex.Pattern.quote(File.pathSeparator))
                .findAll { it }.collect { new File(it) }.findAll { it.directory }
    }

    /**
     * Fecha esta geração para a próxima assumir (recarga em desenvolvimento), sem tocar no servidor
     * nem nas sessões. Com {@code keepData}, também o Hibernate e a segurança continuam (são da próxima).
     */
    void closeForReload(boolean keepData) {
        if (closed.get() || !retired.compareAndSet(false, true)) return
        def shutdown = new GroxModule.Shutdown(true, keepData, true)
        modules.reverseEach { it.stop(shutdown) }
        services?.close()
        modules.reverseEach { it.release(shutdown) }
    }

    /**
     * Desligamento gracioso: health passa a OUT_OF_SERVICE, o servidor para de aceitar
     * conexões e espera as requisições em andamento (até {@code grox.shutdown.timeout} segundos).
     */
    @Override
    void close() {
        if (!closed.compareAndSet(false, true)) return
        modules.reverseEach { it.shuttingDown() }
        if (server != null) {
            server.stopAccepting()
            long deadline = System.currentTimeMillis() + config.getProperty('grox.shutdown.timeout', Integer, 30) * 1000L
            while (server.inFlight.get() > 0 && System.currentTimeMillis() < deadline) Thread.sleep(20)
            if (server.inFlight.get()) log.warn("Desligando com ${server.inFlight.get()} requisição(ões) ainda em andamento")
        }
        // geração já fechada por uma recarga (que falhou): sobram o servidor e as sessões
        boolean generation = retired.compareAndSet(false, true)
        def shutdown = new GroxModule.Shutdown(false, false, generation)
        if (generation) modules.reverseEach { it.stop(shutdown) }
        server?.close()
        managementServer?.close()
        if (generation) services?.close()
        modules.reverseEach { it.release(shutdown) }
        log.info('Grox finalizado')
    }
}
