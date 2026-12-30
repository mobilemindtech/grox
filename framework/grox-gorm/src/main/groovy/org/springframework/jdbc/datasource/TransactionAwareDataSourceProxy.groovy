package org.springframework.jdbc.datasource

import groovy.transform.CompileStatic
import org.grox.data.Persistence
import org.hibernate.engine.spi.SharedSessionContractImplementor

import javax.sql.DataSource
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.SQLException

/**
 * O {@code TransactionAwareDataSourceProxy} do Spring JDBC, que é o bean {@code dataSource} do Grails: com uma
 * transação em andamento na sessão corrente, {@code getConnection()} devolve a conexão dela (o SQL direto vê o que a
 * transação já gravou, não espera os bloqueios dela e é desfeito com ela), e {@code close()} não a fecha. Sem
 * transação, uma conexão do pool. {@code targetDataSource} é o DataSource envolvido (o pool).
 */
@CompileStatic
class TransactionAwareDataSourceProxy implements DataSource {
    @Delegate
    DataSource targetDataSource

    TransactionAwareDataSourceProxy() {}

    TransactionAwareDataSourceProxy(DataSource targetDataSource) { this.targetDataSource = targetDataSource }

    @Override
    Connection getConnection() throws SQLException {
        Connection current = transactionConnection()
        current == null ? targetDataSource.connection : (Connection) Proxy.newProxyInstance(TransactionAwareDataSourceProxy.classLoader,
                [Connection] as Class<?>[], new SharedConnection(current))
    }

    /** Conexão da transação corrente, se ela é do mesmo pool (o Datastore pode ter sido trocado, ou o proxy ser de outro banco). */
    private Connection transactionConnection() {
        def holder = Persistence.currentHolder()
        if (holder == null || !holder.opened || !holder.session.open || !holder.session.transaction.active) return null
        if (!Persistence.datastore?.dataSource?.is(targetDataSource)) return null
        ((SharedSessionContractImplementor) holder.session).jdbcCoordinator.logicalConnection.physicalConnection
    }

    /** A conexão é da transação: {@code close()} só encerra o uso por quem a pediu. */
    @CompileStatic
    private static class SharedConnection implements InvocationHandler {
        private final Connection target
        private boolean closed

        SharedConnection(Connection target) { this.target = target }

        @Override
        Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            switch (method.name) {
                case 'equals': return proxy.is(args[0])
                case 'hashCode': return System.identityHashCode(proxy)
                case 'toString': return "conexão da transação corrente [${target}]".toString()
                case 'close': closed = true; return null
                case 'isClosed': return closed || target.closed
                case 'unwrap': if (((Class) args[0]).isInstance(proxy)) return proxy; break
                case 'isWrapperFor': if (((Class) args[0]).isInstance(proxy)) return true; break
            }
            if (closed) throw new SQLException('Conexão já fechada')
            try {
                return method.invoke(target, args)
            } catch (InvocationTargetException e) {
                throw e.targetException
            }
        }
    }
}
