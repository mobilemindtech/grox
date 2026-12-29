package org.grox

import grails.gorm.multitenancy.Tenants
import org.grox.core.Config
import org.grox.data.Datastore
import org.grox.data.Gorm
import org.grox.data.tenant.TenantSupport
import org.grox.testdomain.Fatura
import org.grox.testdomain.FaturaItem
import org.grails.datastore.mapping.multitenancy.resolvers.SystemPropertyTenantResolver
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

import static org.junit.jupiter.api.Assertions.assertThrows

/** {@code long tenantId}: o 0 inicial conta como não preenchido, como no GORM. */
class TenantPrimitivoTest {

    static Datastore datastore

    @BeforeAll
    static void start() {
        def config = new Config([dataSource: [url: 'jdbc:h2:mem:tenantPrimitivoTest;DB_CLOSE_DELAY=-1', dbCreate: 'create-drop']])
        datastore = new Datastore(config, [Fatura, FaturaItem], TenantPrimitivoTest.classLoader)
        Gorm.init(datastore)
        TenantSupport.configure(new SystemPropertyTenantResolver(), datastore.tenantType)
    }

    @AfterAll
    static void stop() {
        Gorm.reset()
        TenantSupport.reset()
    }

    @Test
    void 'filho novo gravado por cascata recebe o tenant atual'() {
        Long id = (Long) Tenants.withId(118L) {
            Fatura.withTransaction {
                def f = new Fatura(descricao: 'taxas').save(failOnError: true, flush: true)
                // pai já gerenciado: o filho é gravado pelo flush, sem passar pelo save() dele
                def item = new FaturaItem(nome: 'a')
                f.addToItens(item)
                f.save(failOnError: true, flush: true)
                assert item.id != null && item.tenantId == 118L
                f.id
            }
        }
        // pai e filho novos no mesmo save()
        Tenants.withId(118L) {
            Fatura.withTransaction {
                def f = new Fatura(descricao: 'nova')
                f.addToItens(new FaturaItem(nome: 'b'))
                f.save(failOnError: true, flush: true)
            }
            assert Fatura.withSession { Fatura.get(id).itens*.nome } == ['a']   // coleção lazy: precisa da sessão
            assert FaturaItem.list()*.nome.sort() == ['a', 'b']
            // o beforeInsert do filho já vê o tenant
            assert FaturaItem.list()*.tenantNoEvento == [118L, 118L]
        }
        Tenants.withId(7L) { assert FaturaItem.count() == 0 }
    }

    @Test
    void 'get, load e gravacao conferem o tenant numerico, e a associacao chega ao pai de outro tenant'() {
        Long item = (Long) Tenants.withId(21) {   // Integer, convertido para o tipo do tenantId
            Fatura.withTransaction {
                def f = new Fatura(descricao: 'pai')
                f.addToItens(new FaturaItem(nome: 'num'))
                f.save(failOnError: true, flush: true)
                f.itens.first().id
            }
        }
        FaturaItem solto = (FaturaItem) Tenants.withId(21L) {
            FaturaItem.withTransaction {
                assert FaturaItem.load(item).fatura.descricao == 'pai'
                FaturaItem.get(item)
            }
        }
        Tenants.withId(22) {
            FaturaItem.withTransaction {
                assert FaturaItem.get(item) == null
                assert solto.fatura.id != null && Fatura.get(solto.fatura.id) == null
            }
        }
        solto.nome = 'invadido'
        assertThrows(RuntimeException) { Tenants.withId(22) { solto.save(failOnError: true, flush: true) } }
        assert Tenants.withId(21) { FaturaItem.get(item).nome } == 'num'
    }
}
