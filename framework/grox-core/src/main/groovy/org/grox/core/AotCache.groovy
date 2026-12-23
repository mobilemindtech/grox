package org.grox.core

import groovy.transform.CompileStatic

import java.lang.management.ManagementFactory

/**
 * Situação do AOT cache da JDK ({@code -XX:AOTCache}) nesta execução, para o log de subida. A JVM não a expõe em
 * API: quando recusa o cache (opções de módulo ou classpath diferentes do treino), avisa no console e segue sem ele.
 * No Linux, o cache em uso aparece mapeado em {@code /proc/self/maps}.
 */
@CompileStatic
class AotCache {

    static final String OPTION = '-XX:AOTCache='

    /** O texto do log e se merece aviso (cache pedido, mas recusado pela JVM). */
    static class Status {
        final String text
        final boolean refused

        Status(String text, boolean refused) {
            this.text = text
            this.refused = refused
        }
    }

    static Status current() {
        File maps = new File('/proc/self/maps')
        status(ManagementFactory.runtimeMXBean.inputArguments, maps.canRead() ? maps.readLines() : null)
    }

    /** @param maps as linhas de /proc/self/maps, ou null fora do Linux */
    static Status status(List<String> jvmArgs, List<String> maps) {
        String option = jvmArgs.reverse().find { String a -> a.startsWith(OPTION) }
        String path = option?.substring(OPTION.length())
        if (!path) return new Status('não usado (sem -XX:AOTCache)', false)
        if (maps == null) return new Status("configurado ($path); para conferir se está em uso, -Xlog:aot", false)
        String name = new File(path).name
        if (maps.any { String l -> l.endsWith('/' + name) }) return new Status("em uso ($path)", false)
        new Status("recusado pela JVM ($path), a app subiu sem ele: o motivo está nas linhas [aot] do início do log; " +
                'as opções da JVM e o classpath precisam ser os do treino', true)
    }
}
