package org.grox

import org.grox.core.Config
import org.grox.data.Datastore
import org.grox.data.Gorm
import org.grox.testdomain.Filial
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

/** {@code column: 'emailCco'} é o nome exato da coluna, como no GORM; só o nome deduzido da propriedade vira snake_case. */
class NomeExplicitoTest {

    static Datastore datastore

    @BeforeAll
    static void start() {
        def config = new Config([dataSource: [url: 'jdbc:h2:mem:nomeExplicito;DB_CLOSE_DELAY=-1', dbCreate: 'create-drop']])
        datastore = new Datastore(config, [Filial], NomeExplicitoTest.classLoader)
        Gorm.init(datastore)
    }

    @AfterAll
    static void stop() {
        Gorm.reset()
    }

    private static Object consulta(String sql) {
        datastore.dataSource.connection.withCloseable { c ->
            c.createStatement().executeQuery(sql).with { rs -> rs.next() ? rs.getObject(1) : null }
        }
    }

    @Test
    void 'tabela e colunas com o nome escrito no mapping'() {
        def colunas = []
        datastore.dataSource.connection.withCloseable { c ->
            def rs = c.createStatement().executeQuery("select column_name from information_schema.columns where table_name = 'FILIALANTIGA'")
            while (rs.next()) colunas << rs.getString(1)
        }
        assert colunas as Set == ['ID', 'VERSION', 'NOME', 'EMAILCCO', 'FONE_FIXO', 'MATRIZID', 'Order'] as Set
    }

    @Test
    void 'grava, le e consulta por elas'() {
        Long id = (Long) Filial.withTransaction {
            def matriz = new Filial(nome: 'matriz').save(failOnError: true)
            new Filial(nome: 'centro', emailCco: 'recepcao@exemplo.com', matriz: matriz).save(failOnError: true, flush: true).id
        }
        assert consulta("select emailCco from filialAntiga where id = ${id}") == 'recepcao@exemplo.com'
        Filial.withNewSession {
            assert Filial.findByEmailCco('recepcao@exemplo.com').with { it.id == id && matriz.nome == 'matriz' }
            assert Filial.list(sort: 'emailCco', order: 'desc').size() == 2
        }
    }
}
