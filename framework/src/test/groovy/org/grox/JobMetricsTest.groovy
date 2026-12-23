package org.grox

import org.grox.management.Metrics
import org.grox.plugins.quartz.JobScheduler
import org.junit.jupiter.api.Test

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class JobMetricsTest {

    static class PresoJob {
        static triggers = { cron name: 'preso "x"', cronExpression: '0 0 3 * * ?' }
        CountDownLatch entrou = new CountDownLatch(1), solta = new CountDownLatch(1)

        def execute() {
            entrou.countDown()
            solta.await(10, TimeUnit.SECONDS)
            throw new IllegalStateException('falhou')
        }
    }

    @Test
    void 'execução em andamento, falha e total por job'() {
        def job = new PresoJob()
        def jobs = new JobScheduler()
        jobs.register(job)
        def metrics = new Metrics()
        metrics.contributors << (jobs.&metrics as java.util.function.Consumer)
        metrics.contributors.add(0, { throw new IllegalStateException('módulo com defeito') } as java.util.function.Consumer)
        String rotulos = '{job="PresoJob",trigger="preso \\"x\\""}'
        try {
            assert metrics.prometheus().contains("grox_job_running$rotulos 0\n")
            jobs.triggerNow('PresoJob')
            assert job.entrou.await(5, TimeUnit.SECONDS)
            Thread.sleep(50)
            String p = metrics.prometheus()
            assert p.contains("grox_job_running$rotulos 1\n") && p.contains("grox_job_runs_total$rotulos 0\n")
            assert p.readLines().find { it.startsWith("grox_job_running_seconds$rotulos ") }.tokenize(' ').last().toDouble() > 0
            assert !p.contains('grox_job_last_finished')
        } finally {
            job.solta.countDown()
            jobs.close()   // espera a execução terminar
        }
        String p = metrics.prometheus()
        assert p.contains("grox_job_running$rotulos 0\n") && p.contains("grox_job_runs_total$rotulos 1\n")
        assert p.contains("grox_job_failures_total$rotulos 1\n") && p.contains('grox_job_last_finished_timestamp_seconds')
        // cada métrica com um só TYPE e as amostras juntas, como o formato exige
        def tipos = p.readLines().findAll { it.startsWith('# TYPE') }
        assert tipos == tipos.toUnique()
    }
}
