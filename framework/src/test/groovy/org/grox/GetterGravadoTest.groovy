package org.grox

import org.grox.core.Config
import org.grox.data.Datastore
import org.grox.data.Gorm
import org.grox.testdomain.Medida
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

/** O GORM grava o que o getter devolve: propriedade calculada por um getter da classe vai para a coluna. */
class GetterGravadoTest {

    static Datastore datastore

    @BeforeAll
    static void start() {
        def config = new Config([dataSource: [url: 'jdbc:h2:mem:getterGravadoTest;DB_CLOSE_DELAY=-1', dbCreate: 'create-drop']])
        datastore = new Datastore(config, [Medida], GetterGravadoTest.classLoader)
        Gorm.init(datastore)
    }

    @AfterAll
    static void stop() {
        Gorm.reset()
    }

    private static Object coluna(String nome, Long id) {
        datastore.dataSource.connection.withCloseable { c ->
            def rs = c.createStatement().executeQuery("select ${nome} from medida where id = ${id}".toString())
            rs.next()
            rs.getObject(1)
        }
    }

    @Test
    void 'getter da classe define o valor gravado'() {
        Long id = (Long) Medida.withTransaction { new Medida(nome: 'braço', medida1: 10, medida2: 14).save(failOnError: true, flush: true).id }
        assert coluna('valor', id) == 12 && coluna('rotulo', id) == 'Medida braço' && coluna('medida1', id) == 10
        Medida.withTransaction { Medida.get(id).medida2 = 20 }
        assert coluna('valor', id) == 15
        Medida.withNewSession { assert Medida.get(id).with { valor == 15 && rotulo == 'Medida braço' && nome == 'braço' } }
        assert Medida.findByRotulo('Medida braço')?.id == id
        Medida.withTransaction { Medida.get(id).rotulo = 'x' }
        assert coluna('rotulo', id) == 'x'
    }
}
