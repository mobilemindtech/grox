package org.springframework.jdbc.datasource

import java.sql.Connection

/**
 * Compatibilidade com o {@code ConnectionHolder} do Spring JDBC, só para o código compilar: o Grox não vincula
 * conexões à thread, então nenhum é devolvido por {@code TransactionSynchronizationManager}.
 */
class ConnectionHolder {
    final Map connectionHandle

    ConnectionHolder(Connection connection) { connectionHandle = [connection: connection] }

    Connection getConnection() { (Connection) connectionHandle.connection }

    void clear() {}
}
