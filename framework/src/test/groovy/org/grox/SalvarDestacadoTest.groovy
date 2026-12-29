package org.grox

import org.grox.core.Config
import org.grox.data.Datastore
import org.grox.data.Gorm
import org.grox.testdomain.Autor
import org.grox.testdomain.Livro
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

import static org.junit.jupiter.api.Assertions.assertThrows

/** Instância carregada em outra sessão e salva mais de uma vez: o Grox faz merge, e a versão volta para ela, como no GORM. */
class SalvarDestacadoTest {

    static Datastore datastore

    @BeforeAll
    static void start() {
        def config = new Config([dataSource: [url: 'jdbc:h2:mem:salvarDestacadoTest;DB_CLOSE_DELAY=-1', dbCreate: 'create-drop']])
        datastore = new Datastore(config, [Autor, Livro], SalvarDestacadoTest.classLoader)
        Gorm.init(datastore)
    }

    @AfterAll
    static void stop() {
        Gorm.reset()
    }

    private static Autor novo() {
        (Autor) Autor.withNewSession { new Autor(nome: 'inicial').save(failOnError: true, flush: true) }
    }

    private static Autor banco(Autor a) {
        (Autor) Autor.withNewSession { Autor.get(a.id) }
    }

    private static void confere(Autor a, String nome) {
        Autor b = banco(a)
        assert b.nome == nome && b.version == a.version
    }

    @Test
    void 'em sessoes diferentes, com flush'() {
        Autor a = novo()
        for (n in ['v1', 'v2', 'v3']) Autor.withNewSession { a.nome = n; a.save(failOnError: true, flush: true) }
        confere(a, 'v3')
    }

    @Test
    void 'em sessoes diferentes, com o flush do commit'() {
        Autor a = novo()
        for (n in ['v1', 'v2', 'v3']) Autor.withNewSession { a.nome = n; a.save(failOnError: true) }
        confere(a, 'v3')
    }

    @Test
    void 'na mesma transacao, com flush, auto flush de uma consulta e sem flush'() {
        Autor a = novo()
        Autor.withNewSession {
            Autor.withTransaction {
                a.nome = 'v1'
                a.save(failOnError: true, flush: true)
                a.nome = 'v2'
                a.save(failOnError: true)
                assert Autor.countByNome('v2') == 1   // auto flush
                a.nome = 'v3'
                a.save(failOnError: true)
                a.nome = 'v4'
                a.save(failOnError: true)
            }
        }
        confere(a, 'v4')
    }

    @Test
    void 'rollback devolve a versao, e a nova tentativa grava'() {
        Autor a = novo()
        Long versao = a.version
        assertThrows(IllegalStateException) {
            Autor.withNewSession {
                Autor.withTransaction {
                    a.nome = 'v1'
                    a.save(failOnError: true, flush: true)
                    throw new IllegalStateException('falha')
                }
            }
        }
        assert a.version == versao && banco(a).nome == 'inicial'
        Autor.withNewSession { a.save(failOnError: true, flush: true) }
        confere(a, 'v1')
    }

    @Test
    void 'attach e depois save em outra sessao'() {
        Autor a = novo()
        Autor.withNewSession { Autor.withTransaction { a.nome = 'v1'; a.attach() } }
        Autor.withNewSession { a.nome = 'v2'; a.save(failOnError: true, flush: true) }
        confere(a, 'v2')
    }

    @Test
    void 'alteracao concorrente continua recusada'() {
        Autor a = novo()
        Autor outra = banco(a)
        Autor.withNewSession { outra.nome = 'outra'; outra.save(failOnError: true, flush: true) }
        a.nome = 'velha'
        assertThrows(RuntimeException) { Autor.withNewSession { a.save(failOnError: true, flush: true) } }
        assertThrows(RuntimeException) { Autor.withNewSession { a.save(failOnError: true, flush: true) } }
        assert banco(a).nome == 'outra'
    }
}
