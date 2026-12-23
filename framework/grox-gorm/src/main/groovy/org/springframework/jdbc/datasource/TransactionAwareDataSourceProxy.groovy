package org.springframework.jdbc.datasource

import javax.sql.DataSource

/**
 * Compatibilidade com o {@code TransactionAwareDataSourceProxy} do Spring JDBC, só para o código compilar: o bean
 * {@code dataSource} do Grox é o pool, nunca este proxy; {@code targetDataSource} é o DataSource envolvido.
 */
class TransactionAwareDataSourceProxy implements DataSource {
    @Delegate
    DataSource targetDataSource

    TransactionAwareDataSourceProxy() {}

    TransactionAwareDataSourceProxy(DataSource targetDataSource) { this.targetDataSource = targetDataSource }
}
