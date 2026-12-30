package org.grox

import org.grox.core.Config
import org.grox.data.Datastore
import org.grox.data.Gorm
import org.grox.testdomain.Medida
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy

import java.sql.Connection
import java.sql.SQLException

/** SQL direto pelo bean {@code dataSource} roda na transação corrente, como no Grails. */
class DataSourceTransacaoTest {

    static Datastore datastore
    static TransactionAwareDataSourceProxy dataSource

    @BeforeAll
    static void start() {
        // LOCK_TIMEOUT curto: em outra conexão, o update esperaria a própria transação
        def config = new Config([dataSource: [url: 'jdbc:h2:mem:dataSourceTransacao;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=300', dbCreate: 'create-drop']])
        datastore = new Datastore(config, [Medida], DataSourceTransacaoTest.classLoader)
        Gorm.init(datastore)
        dataSource = new TransactionAwareDataSourceProxy(datastore.dataSource)
    }

    @AfterAll
    static void stop() {
        Gorm.reset()
    }

    private static String nome(Long id) { Medida.withNewSession { Medida.get(id)?.nome } }

    /** Como o groovy.sql.Sql: pede a conexão ao dataSource, usa e fecha. */
    private static <T> T comando(String sql, List valores, Closure<T> uso) {
        dataSource.connection.withCloseable { c ->
            c.prepareStatement(sql).withCloseable { ps ->
                valores.eachWithIndex { v, i -> ps.setObject(i + 1, v) }
                uso(ps)
            }
        }
    }

    private static int executa(String sql, Object... valores) { comando(sql, valores.toList()) { it.executeUpdate() } }

    private static Object consulta(String sql, Object... valores) {
        comando(sql, valores.toList()) { ps -> ps.executeQuery().with { rs -> rs.next() ? rs.getObject(1) : null } }
    }

    private static int emUso() { datastore.dataSource.hikariPoolMXBean.activeConnections }

    @Test
    void 'na transacao, usa a conexao dela'() {
        Long id = (Long) Medida.withTransaction {
            def m = new Medida(nome: 'a').save(failOnError: true, flush: true)
            assert consulta('select nome from medida where id = ?', m.id) == 'a'   // ainda sem commit
            assert executa('update medida set nome = ? where id = ?', 'b', m.id) == 1   // a linha está bloqueada pela transação
            assert emUso() == 1
            m.id
        }
        assert nome(id) == 'b' && emUso() == 0
    }

    @Test
    void 'o rollback desfaz o SQL direto'() {
        Long id = (Long) Medida.withTransaction { new Medida(nome: 'a').save(failOnError: true).id }
        Medida.withTransaction { status ->
            executa('update medida set nome = ? where id = ?', 'b', id)
            status.setRollbackOnly()
        }
        assert nome(id) == 'a'
    }

    @Test
    void 'close nao fecha a conexao da transacao'() {
        Medida.withTransaction {
            Connection c = dataSource.connection
            assert c.isWrapperFor(Connection) && c == c && !c.closed
            c.close()
            assert c.closed
            try {
                c.createStatement()
                assert false
            } catch (SQLException ignored) { }
            assert new Medida(nome: 'depois').save(flush: true)?.id
            assert !dataSource.connection.closed
        }
        assert emUso() == 0
    }

    @Test
    void 'sem transacao, uma conexao do pool'() {
        Medida.withNewSession {
            dataSource.connection.withCloseable { assert it.autoCommit && emUso() == 1 }
        }
        dataSource.connection.withCloseable { assert it.autoCommit }
        assert emUso() == 0
    }

    @Test
    void 'withNewTransaction usa a conexao dela, e a de fora segue'() {
        Medida.withTransaction {
            def fora = consulta('select session_id()')
            Medida.withNewTransaction { assert consulta('select session_id()') != fora }
            assert consulta('select session_id()') == fora
        }
    }
}
