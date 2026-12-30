package org.grox

import org.grox.core.Config
import org.grox.data.Datastore
import org.grox.data.Gorm
import org.grox.testdomain.Assunto
import org.grox.testdomain.Prova
import org.grox.testdomain.Questao
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

/** {@code static mapping = { questoes sort: 'numero', order: 'desc' }}: a coleção vem do banco nessa ordem, como no GORM. */
class OrdemAssociacaoTest {

    static Datastore datastore

    @BeforeAll
    static void start() {
        def config = new Config([dataSource: [url: 'jdbc:h2:mem:ordemAssociacaoTest;DB_CLOSE_DELAY=-1', dbCreate: 'create-drop']])
        datastore = new Datastore(config, [Prova, Questao, Assunto], OrdemAssociacaoTest.classLoader)
        Gorm.init(datastore)
    }

    @AfterAll
    static void stop() {
        Gorm.reset()
    }

    @Test
    void 'colecao na ordem do mapping'() {
        List<Integer> numeros = [7, 3, 12, 1, 9, 5, 30, 2]
        Long id = (Long) Prova.withTransaction {
            def assuntos = ['c', 'a', 'd', 'b'].collect { new Assunto(nome: it).save(failOnError: true) }
            def prova = new Prova(nome: 'p')
            numeros.eachWithIndex { n, i -> prova.addToQuestoes(new Questao(numero: n, assunto: assuntos[3 - i % 4])) }
            assuntos.each { prova.addToAssuntos(it) }
            prova.save(failOnError: true, flush: true)
            prova.questoes.each { it.revisada = prova }
            prova.id
        }
        Prova.withNewSession {
            def p = Prova.get(id)
            assert p.questoes*.numero == numeros.sort(false).reverse()
            assert p.questoes.iterator().next().numero == 30
            assert p.assuntos*.nome == ['a', 'b', 'c', 'd']
            // por associação: pela chave dela, como no GORM
            assert p.revisoes.size() == 8 && p.revisoes*.assunto*.id == p.revisoes*.assunto*.id.sort(false)
        }
        // id de outro tipo numérico (JSON lido pelo Gson) ou texto
        Prova.withNewSession { assert [Prova.get(id.doubleValue()), Prova.read(id.intValue()), Prova.get(id as BigDecimal), Prova.get(id.toString())].every { it?.id == id } && Prova.exists(id.doubleValue()) }
        // também com a coleção trazida na própria consulta
        Prova.withNewSession {
            assert Prova.executeQuery('from Prova p join fetch p.questoes where p.id = ?1', [id])[0].questoes*.numero == numeros.sort(false).reverse()
        }
    }
}
