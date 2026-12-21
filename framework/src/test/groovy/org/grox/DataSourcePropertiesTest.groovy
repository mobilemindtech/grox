package org.grox

import org.grox.data.Datastore
import org.junit.jupiter.api.Test

/**
 * {@code dataSource.properties} no HikariCP como no {@code RelaxedDataBinder} do Grails: chaves do pool do Tomcat
 * (comuns em apps antigas: {@code jmxEnabled}, {@code maxActive}...) são ignoradas, em vez de derrubar a subida.
 */
class DataSourcePropertiesTest {

    /** Os setters do HikariDataSource usados no teste (o HikariCP não está no classpath dos testes). */
    static class Pool {
        int minimumIdle
        int maximumPoolSize
        long connectionTimeout
        boolean autoCommit = true
        String connectionTestQuery
    }

    @Test
    void 'chaves sem setter no HikariCP são ignoradas e as demais aplicadas com conversão'() {
        def pool = new Pool()
        List<String> ignored = Datastore.applyPoolProperties(pool, [
                jmxEnabled: true, initialSize: 1, maxActive: 3, maxIdle: 25, maxWait: 10000,
                minimumIdle: '2', 'maximum-pool-size': 7, connection_timeout: '4000', autoCommit: 'false',
                connectionTestQuery: 'SELECT 1'])
        assert ignored == ['jmxEnabled', 'initialSize', 'maxActive', 'maxIdle', 'maxWait']
        assert pool.minimumIdle == 2
        assert pool.maximumPoolSize == 7
        assert pool.connectionTimeout == 4000L
        assert !pool.autoCommit
        assert pool.connectionTestQuery == 'SELECT 1'
    }
}
