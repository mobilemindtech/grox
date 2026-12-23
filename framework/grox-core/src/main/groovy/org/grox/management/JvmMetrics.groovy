package org.grox.management

import groovy.transform.CompileStatic

import java.lang.management.GarbageCollectorMXBean
import java.lang.management.ManagementFactory
import java.lang.management.MemoryPoolMXBean
import java.lang.management.MemoryType
import java.lang.management.MemoryUsage

/** Memória, coletor de lixo, threads e CPU da JVM, lidos dos MXBeans a cada coleta. */
@CompileStatic
class JvmMetrics {

    static void write(MetricWriter out) {
        MemoryUsage heap = ManagementFactory.memoryMXBean.heapMemoryUsage
        out.gauge('grox_jvm_heap_used_bytes', heap.used)
        out.gauge('grox_jvm_heap_committed_bytes', heap.committed)
        if (heap.max >= 0) out.gauge('grox_jvm_heap_max_bytes', heap.max)

        long live = 0
        boolean hasLive = false
        for (MemoryPoolMXBean p : ManagementFactory.memoryPoolMXBeans) {
            MemoryUsage u = p.usage
            if (u == null) continue
            // o que sobrou depois da última coleta: é o que mostra vazamento, sem o lixo ainda não coletado
            if (p.type == MemoryType.HEAP) {
                MemoryUsage after = p.collectionUsage
                if (after != null) {
                    live += after.used
                    hasLive = true
                }
                continue
            }
            Map<String, String> labels = Collections.singletonMap('pool', p.name)
            out.gauge('grox_jvm_nonheap_used_bytes', u.used, labels)
            if (u.max >= 0) out.gauge('grox_jvm_nonheap_max_bytes', u.max, labels)
        }
        if (hasLive) out.gauge('grox_jvm_heap_after_gc_bytes', live)

        for (GarbageCollectorMXBean gc : ManagementFactory.garbageCollectorMXBeans) {
            Map<String, String> labels = Collections.singletonMap('gc', gc.name)
            if (gc.collectionCount >= 0) out.counter('grox_jvm_gc_collections_total', gc.collectionCount, labels)
            if (gc.collectionTime >= 0) out.counter('grox_jvm_gc_seconds_total', gc.collectionTime / 1000d, labels)
        }
        out.gauge('grox_jvm_threads', ManagementFactory.threadMXBean.threadCount)
        out.gauge('grox_process_uptime_seconds', ManagementFactory.runtimeMXBean.uptime / 1000d)

        java.lang.management.OperatingSystemMXBean os = ManagementFactory.operatingSystemMXBean
        if (os instanceof com.sun.management.OperatingSystemMXBean) {
            long cpu = ((com.sun.management.OperatingSystemMXBean) os).processCpuTime
            if (cpu >= 0) out.counter('grox_process_cpu_seconds_total', cpu / 1e9d)
        }
    }
}
