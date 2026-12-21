package org.grox.management

import groovy.json.JsonOutput
import groovy.transform.CompileStatic

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * Progresso da subida (equivalente ao {@code grails-startup-progress} do Grails 8.1): o estágio em que a subida
 * está, as fases já medidas, as tarefas que a aplicação reporta ({@link Task}, e a {@code StartupTask} do Grails no módulo grails) e a
 * falha, se houver. Alimenta a página de progresso enquanto a aplicação sobe e o relatório depois
 * ({@link StartupProgressDispatcher}).
 *
 * <p>Os detalhes (fases, tarefas, falha) só vão para quem entrou com o token que a subida escreve no log
 * ({@code ?grailsStartupToken=...}); os demais veem só a barra.
 */
@CompileStatic
class StartupProgress {

    /** Cabeçalho com o estágio, o mesmo do Grails (o {@code run-app} do Grails o usa para saber se a app já atende). */
    static final String PHASE_HEADER = 'Grails-Startup-Phase'
    static final String TOKEN_PARAMETER = 'grailsStartupToken'

    /** Estágios da subida do Grox, com a fração da barra em que cada um começa. */
    enum Stage {
        PREPARING('Descobrindo artefatos e módulos', 0),
        INITIALIZING('Inicializando os módulos (GORM, segurança, views)', 8),
        CREATING_BEANS('Criando services e beans', 40),
        CONFIGURING_WEB('Configurando controllers, rotas e views', 50),
        WAITING('Esperando o Hibernate', 65),
        BOOTSTRAP('Rodando o BootStrap', 80),
        STARTING('Iniciando plugins e jobs', 94),
        READY('Pronta', 100),
        FAILED('A subida falhou', 100)

        final String label
        final int from

        Stage(String label, int from) {
            this.label = label
            this.from = from
        }
    }

    /**
     * A subida em andamento, para as tarefas reportadas de qualquer lugar ({@link #task}); null quando nada registra
     * a subida (aí a tarefa não faz nada).
     */
    static volatile StartupProgress current

    /** O token vale para a JVM inteira (as gerações da recarga também), como no Grails. */
    private static final String TOKEN = newToken()

    final String application
    final String runId = UUID.randomUUID().toString()
    final boolean showDetails
    /** Módulos da aplicação: cada estágio de módulo avança a barra por módulo concluído. */
    int moduleCount = 1
    private final long startNanos = System.nanoTime()
    private volatile long endNanos
    /** Tempo de JVM até a aplicação ficar pronta (inclui a carga de classes antes do {@code main}). */
    private volatile long jvmUptimeAtReady
    private volatile Stage stage = Stage.PREPARING
    private volatile String activity
    private volatile long activityStart
    private final Map<Stage, AtomicInteger> doneInStage = new ConcurrentHashMap<>()
    /** Fases concluídas, na ordem, com o tempo em ms. */
    private final List<Map<String, Object>> phases = new CopyOnWriteArrayList<>()
    private final List<Task> tasks = new CopyOnWriteArrayList<>()
    private volatile Throwable failure
    private volatile Stage failedStage
    /** Última consulta de status de um navegador (para esperar que ele veja a falha antes de sair). */
    private volatile long lastPoll
    private volatile boolean failureDelivered
    private volatile String cookieName = 'GROX_STARTUP'

    StartupProgress(String application, boolean showDetails) {
        this.application = application
        this.showDetails = showDetails
    }

    void usePort(int port) {
        if (port > 0) cookieName = "GROX_STARTUP_${port}".toString()
    }

    // --- o que a subida informa ---

    /** Uma fase começou ({@code scan}, {@code gorm.initialize}, {@code services e beans}...). */
    void begin(String phase) {
        Stage s = stageOf(phase)
        if (s != null && s.ordinal() > stage.ordinal() && stage != Stage.FAILED) stage = s
        activity = phase
        activityStart = System.nanoTime()
    }

    /** Uma fase terminou, com o tempo dela. */
    void finished(String phase, long millis) {
        if (millis > 0) phases << ([name: (Object) phase, millis: (Object) millis] as Map<String, Object>)
        Stage s = stageOf(phase)
        if (s != null) doneInStage.computeIfAbsent(s) { new AtomicInteger() }.incrementAndGet()
        if (activity == phase) activity = null
    }

    void ready() {
        if (stage == Stage.FAILED) return
        endNanos = System.nanoTime()
        jvmUptimeAtReady = java.lang.management.ManagementFactory.runtimeMXBean.uptime
        stage = Stage.READY
        activity = null
    }

    void failed(Throwable error) {
        if (stage == Stage.READY || stage == Stage.FAILED) return
        endNanos = System.nanoTime()
        failedStage = stage
        failure = error
        stage = Stage.FAILED
    }

    Stage getStage() { stage }

    boolean isStarting() { stage != Stage.READY && stage != Stage.FAILED }

    Throwable getFailure() { failure }

    /**
     * Depois de uma falha: se um navegador acompanhava a página (consulta nos últimos 3 s), espera até ele receber a
     * falha (no máximo {@code maxMillis}), para a página mostrá-la antes de o processo sair.
     */
    void awaitFailureSeen(long maxMillis) {
        if (System.currentTimeMillis() - lastPoll > 3000) return
        long deadline = System.currentTimeMillis() + maxMillis
        while (!failureDelivered && System.currentTimeMillis() < deadline) Thread.sleep(50)
    }

    private static Stage stageOf(String phase) {
        if (phase == 'scan') return Stage.PREPARING
        if (phase == 'services e beans') return Stage.CREATING_BEANS
        int dot = phase.lastIndexOf('.')
        String step = dot >= 0 ? phase.substring(dot + 1) : phase
        switch (step) {
            case 'initialize': return Stage.INITIALIZING
            case 'web': return Stage.CONFIGURING_WEB
            case 'aguardando': return Stage.WAITING
            case 'bootStrap': return Stage.BOOTSTRAP
            case 'started': return Stage.STARTING
            default: return null
        }
    }

    // --- tarefas da aplicação ---

    /**
     * Começa uma tarefa longa da subida ("n de m, agora em X"); {@code total} negativo quando não se sabe. Sem uma
     * subida registrada, devolve uma tarefa que não faz nada. Feche com {@link Task#close} (ou {@code withCloseable}).
     */
    static Task task(String description, int total) {
        StartupProgress p = current
        Task t = new Task(description, total)
        if (p != null && p.starting) p.tasks << t
        t
    }

    static class Task implements AutoCloseable {
        final String description
        final int total
        final long startNanos = System.nanoTime()
        final AtomicInteger completed = new AtomicInteger()
        volatile String item
        volatile long endNanos

        Task(String description, int total) {
            this.description = description
            this.total = total
        }

        /** Passa ao próximo item (o anterior conta como concluído). */
        void startItem(String name) {
            endItem()
            item = name
        }

        void endItem() {
            if (item != null) {
                completed.incrementAndGet()
                item = null
            }
        }

        @Override
        void close() {
            endItem()
            if (endNanos == 0L) endNanos = System.nanoTime()
        }
    }

    // --- o que a página e o relatório recebem ---

    int getPercent() {
        Stage s = stage
        if (s == Stage.READY || s == Stage.FAILED) return 100
        Stage next = Stage.values()[s.ordinal() + 1]
        int done = doneInStage[s]?.get() ?: 0
        int per = s == Stage.PREPARING || s == Stage.CREATING_BEANS ? 1 : Math.max(1, moduleCount)
        Math.min(next.from - 1, s.from + (int) ((next.from - s.from) * Math.min(1d, done / (double) per)))
    }

    /** O estado em JSON; {@code details} só para quem entrou com o token. */
    String json(boolean details, boolean signInForDetails) {
        Map<String, Object> m = status(details, signInForDetails)
        JsonOutput.toJson(m)
    }

    Map<String, Object> status(boolean details, boolean signInForDetails) {
        long now = System.nanoTime()
        long end = endNanos ?: now
        Stage s = stage
        Map<String, Object> m = [
                runId           : (Object) runId,
                application     : application,
                phase           : s.name(),
                label           : s.label,
                progress        : percent,
                elapsedMillis   : (end - startNanos).intdiv(1_000_000),
                showDetails     : details,
                signInForDetails: signInForDetails] as Map<String, Object>
        if (details) {
            m.groovy = GroovySystem.version
            m.java = Runtime.version().toString()
            if (activity) {
                m.activity = activity
                m.activityMillis = (now - activityStart).intdiv(1_000_000)
            }
            m.phases = new ArrayList<Object>(phases)
            m.slowestPhases = phases.sort(false) { Map<String, Object> a, Map<String, Object> b ->
                ((Long) b.millis) <=> ((Long) a.millis)
            }.take(5)
            m.tasks = tasks.collect { Task t ->
                long tEnd = t.endNanos ?: now
                Map<String, Object> tm = [description: (Object) t.description, completed: t.completed.get(), total: t.total,
                                          running: t.endNanos == 0L, millis: (tEnd - t.startNanos).intdiv(1_000_000)] as Map<String, Object>
                if (t.item != null) tm.item = t.item
                tm
            }
            if (s == Stage.READY) m.jvmUptimeMillis = jvmUptimeAtReady
            if (s == Stage.FAILED && failure != null) {
                def trace = new StringWriter()
                failure.printStackTrace(new PrintWriter(trace))
                m.failedPhase = failedStage?.name()
                m.failure = [type: failure.class.name, message: failure.message, stackTrace: trace.toString()]
            }
        }
        m
    }

    /** Uma consulta de status respondida (a falha conta como vista quando sai para um navegador com detalhes). */
    void polled(boolean details) {
        lastPoll = System.currentTimeMillis()
        if (stage == Stage.FAILED) failureDelivered = true
    }

    // --- acesso aos detalhes ---

    boolean isSignInRequired() { showDetails }

    String signInQuery() { "${TOKEN_PARAMETER}=${TOKEN}".toString() }

    /** Com o token certo na query: o caminho sem ele (para o redirect que grava o cookie); senão null. */
    String signInRedirect(String path, String query) {
        if (!showDetails || !query) return null
        boolean ok = false
        List<String> kept = []
        for (String p : query.split('&')) {
            if (p.startsWith(TOKEN_PARAMETER + '=')) ok |= matches(p.substring(TOKEN_PARAMETER.length() + 1))
            else if (p) kept << p
        }
        ok ? (kept ? path + '?' + kept.join('&') : path) : null
    }

    String signInCookie() {
        "${cookieName}=${TOKEN}; Path=/; HttpOnly; SameSite=Strict".toString()
    }

    boolean showsDetails(List<String> cookieHeaders) {
        if (!showDetails || !cookieHeaders) return false
        for (String header : cookieHeaders) {
            for (String c : header.split(';')) {
                String t = c.trim()
                if (t.startsWith(cookieName + '=') && matches(t.substring(cookieName.length() + 1))) return true
            }
        }
        false
    }

    private static boolean matches(String candidate) {
        MessageDigest.isEqual(TOKEN.getBytes(StandardCharsets.US_ASCII), candidate.getBytes(StandardCharsets.US_ASCII))
    }

    private static String newToken() {
        byte[] bytes = new byte[32]
        new SecureRandom().nextBytes(bytes)
        Base64.urlEncoder.withoutPadding().encodeToString(bytes)
    }
}
