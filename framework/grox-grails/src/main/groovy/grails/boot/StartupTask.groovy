package grails.boot

import groovy.transform.CompileStatic
import org.grox.management.StartupProgress

/**
 * Tarefa longa da subida com progresso ("n de m, agora em X"), como a do Grails 8.1: aparece na página de progresso
 * e no relatório da subida ({@code grails.startup.progress.*}). Sem nada registrando a subida, não faz nada.
 * <pre>
 * StartupTask.start(applicationContext, 'Carregando tabelas', tabelas.size()).withCloseable { task ->
 *     tabelas.each { task.startItem(it.nome); carregar(it) }
 * }
 * </pre>
 */
@CompileStatic
final class StartupTask implements AutoCloseable {

    private final StartupProgress.Task task

    private StartupTask(StartupProgress.Task task) {
        this.task = task
    }

    /** O contexto (o {@code applicationContext} do Grails) é aceito por compatibilidade; o Grox não precisa dele. */
    static StartupTask start(Object context, String description, int total) {
        new StartupTask(StartupProgress.task(description, total))
    }

    static StartupTask start(String description, int total) {
        new StartupTask(StartupProgress.task(description, total))
    }

    /** Se a subida está sendo registrada (a página ou o relatório ligados e a subida em andamento). */
    static boolean isRecorded(Object context) {
        StartupProgress.current?.starting ?: false
    }

    /** Passa ao próximo item (o anterior conta como concluído). */
    void startItem(String name) { task.startItem(name) }

    void endItem() { task.endItem() }

    @Override
    void close() { task.close() }
}
