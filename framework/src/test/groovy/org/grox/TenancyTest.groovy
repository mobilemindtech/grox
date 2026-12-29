package org.grox

import grails.gorm.multitenancy.Tenants
import org.grox.core.Config
import org.grox.data.Datastore
import org.grox.data.Gorm
import org.grox.data.Persistence
import org.grox.data.tenant.TenantSupport
import org.grox.testdomain.Autor
import org.grox.testdomain.Empresa
import org.grox.testdomain.Ficha
import org.grox.testdomain.FichaAnamnese
import org.grox.testdomain.Livro
import org.grox.testdomain.Nota
import org.grails.datastore.mapping.multitenancy.exceptions.TenantNotFoundException
import org.grails.datastore.mapping.multitenancy.resolvers.SystemPropertyTenantResolver
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager

import static org.junit.jupiter.api.Assertions.assertThrows

class TenancyTest {

    static Datastore datastore

    @BeforeAll
    static void start() {
        def config = new Config([dataSource: [url: 'jdbc:h2:mem:tenancyTest;DB_CLOSE_DELAY=-1', dbCreate: 'create-drop']])
        datastore = new Datastore(config, [Autor, Livro, Nota, Ficha, FichaAnamnese, Empresa], TenancyTest.classLoader)
        Gorm.init(datastore)
        TenantSupport.configure(new SystemPropertyTenantResolver(), datastore.tenantType)
    }

    @AfterAll
    static void stop() {
        Gorm.reset()
        TenantSupport.reset()
        System.clearProperty(SystemPropertyTenantResolver.PROPERTY)
    }

    @Test
    void 'discriminador: preenchido no save, filtra consultas, get, count, HQL e finders'() {
        assert datastore.multiTenancy && datastore.ormXml.contains('<tenant-id name="tenantId"><column nullable="false"/></tenant-id>')
        Tenants.withId('acme') {
            new Nota(texto: 'a1').save(failOnError: true)
            new Nota(texto: 'a2').save(failOnError: true)
        }
        Nota b1 = (Nota) Tenants.withId('globex') { new Nota(texto: 'b1').save(failOnError: true) }
        assert b1.tenantId == 'globex'

        Tenants.withId('acme') {
            assert Tenants.currentId() == 'acme'
            assert Nota.list()*.texto.sort() == ['a1', 'a2']
            assert Nota.count() == 2
            assert Nota.get(b1.id) == null
            assert Nota.findByTexto('b1') == null
            assert Nota.executeQuery('select n.texto from Nota n') .sort() == ['a1', 'a2']
            assert Nota.findAllByTextoLike('%1')*.texto == ['a1']
        }
        Tenants.withoutId {
            assert Nota.count() >= 3
            assert Nota.list()*.tenantId.toSet().containsAll(['acme', 'globex'])
        }
    }

    @Test
    void 'validate e save nao carregam a associacao lazy, nem a de um tenant que nao e o atual'() {
        Long id = (Long) Tenants.withId('val-acme') {
            def nota = new Nota(texto: 'da empresa').save(failOnError: true, flush: true)
            new Empresa(nome: 'antes', nota: nota).save(failOnError: true, flush: true).id
        }
        // sem tenant, como num job: a nota existe, mas o filtro a esconde
        Empresa.withNewSession {
            def e = Empresa.get(id)
            e.nome = 'depois'
            assert e.validate()
            e.save(failOnError: true, flush: true)
            assert !org.hibernate.Hibernate.isInitialized(e.nota)
        }
        Empresa.withNewSession { assert Empresa.get(id).nome == 'depois' }
    }

    @Test
    void 'associacao para-um chega ao registro de outro tenant, get e consultas nao, como no GORM'() {
        Nota alheia = (Nota) Tenants.withId('as-a') { new Nota(texto: 'assoc').save(failOnError: true, flush: true) }
        Long id = (Long) Tenants.withId('as-a') { new Empresa(nome: 'assoc', nota: alheia).save(failOnError: true, flush: true).id }
        Closure leituras = {
            assert Empresa.get(id).nota.texto == 'assoc'
            assert Empresa.executeQuery('from Empresa e left join fetch e.nota where e.id = ?1', [id])*.nota*.texto == ['assoc']
            assert Empresa.executeQuery('select count(e) from Empresa e where e.nota.texto = ?1', ['assoc']) == [1L]
            assert Empresa.createCriteria().list { nota { eq 'texto', 'assoc' } }.size() == 1
        }
        Tenants.withId('as-b') {
            Empresa.withTransaction {
                leituras()
                // já carregada na sessão pela associação, e mesmo assim o get não a devolve
                assert Nota.get(alheia.id) == null && Nota.read(alheia.id) == null && !Nota.exists(alheia.id)
                assert Nota.getAll([alheia.id]) == [null]
                assert Nota.executeQuery('from Nota n where n.id = ?1', [alheia.id]).empty
                assertThrows(org.hibernate.ObjectNotFoundException) { Nota.load(alheia.id) }
            }
        }
        // sem tenant (job)
        Empresa.withNewSession {
            Empresa.withTransaction {
                leituras()
                assertThrows(TenantNotFoundException) { Nota.get(alheia.id) }
            }
        }
        Tenants.withId('as-a') { Nota.withTransaction { assert Nota.load(alheia.id).texto == 'assoc' } }
        Tenants.withoutId { assert Nota.get(alheia.id).texto == 'assoc' && Nota.load(alheia.id).texto == 'assoc' }
    }

    @Test
    void 'registro de outro tenant nao e alterado nem apagado'() {
        Map<String, Closure> tentativas = [
                save          : { Nota n, Long e -> n.save(failOnError: true, flush: true) },
                merge         : { Nota n, Long e -> n.merge(flush: true) },
                attach        : { Nota n, Long e -> n.attach(); Persistence.currentSession().flush() },
                delete        : { Nota n, Long e -> n.delete(flush: true) },
                'id forjado'  : { Nota n, Long e ->
                    def f = new Nota(texto: 'invadido')
                    f.id = n.id
                    f.version = 0
                    f.save(failOnError: true, flush: true)
                },
                'pela associação': { Nota n, Long e ->
                    def m = Empresa.get(e).nota
                    m.texto = 'invadido'
                    m.save(failOnError: true, flush: true)
                },
                'delete pela associação': { Nota n, Long e ->
                    def emp = Empresa.get(e)
                    def m = emp.nota
                    emp.nota = null
                    m.delete(flush: true)
                },
        ]
        tentativas.each { String nome, Closure tentativa ->
            Nota n = (Nota) Tenants.withId('gr-a') { new Nota(texto: 'original').save(failOnError: true, flush: true) }
            Long e = (Long) Tenants.withId('gr-a') { new Empresa(nome: nome, nota: n).save(failOnError: true, flush: true).id }
            n.texto = 'invadido'
            assertThrows(RuntimeException, { Tenants.withId('gr-b') { Nota.withTransaction { tentativa(n, e) } } }, nome)
            Nota banco = (Nota) Tenants.withoutId { Nota.get(n.id) }
            assert banco?.texto == 'original' && banco.tenantId == 'gr-a' : nome
        }
        // o próprio tenant e withoutId continuam gravando uma instância destacada
        Nota n = (Nota) Tenants.withId('gr-a') { new Nota(texto: 'original').save(failOnError: true, flush: true) }
        n.texto = 'dono'
        Tenants.withId('gr-a') { n.save(failOnError: true, flush: true) }
        assert Tenants.withoutId { Nota.get(n.id).texto } == 'dono'
        n = (Nota) Tenants.withId('gr-a') { Nota.get(n.id) }
        n.texto = 'root'
        Tenants.withoutId { n.save(failOnError: true, flush: true) }
        assert Tenants.withId('gr-a') { Nota.get(n.id).texto } == 'root'
    }

    @Test
    void 'resolver, ausencia de tenant e tenant protegido no binding'() {
        System.setProperty(SystemPropertyTenantResolver.PROPERTY, 'initech')
        try {
            new Nota(texto: 'i1', tenantId: 'acme').save(failOnError: true)
            assert Nota.findByTexto('i1').tenantId == 'initech'
            assert Tenants.currentId() == 'initech'
        } finally {
            System.clearProperty(SystemPropertyTenantResolver.PROPERTY)
        }
        assertThrows(TenantNotFoundException) { Nota.list() }
        assertThrows(TenantNotFoundException) { new Nota(texto: 'x').save() }
        assertThrows(TenantNotFoundException) { Tenants.currentId() }
        assert Tenants.currentIdOrNull() == null
        // classes comuns não exigem tenant
        assert Autor.count() >= 0
        assertThrows(TenantNotFoundException) { Tenants.withoutId { new Nota(texto: 'sem').save() } }
        // o binding nunca aceita tenantId (protegido); em withoutId ele é atribuído explicitamente
        Tenants.withoutId {
            def n = new Nota(texto: 'explicito', tenantId: 'ignorado')
            assert n.tenantId == null
            n.tenantId = 'globex'
            n.save(failOnError: true)
        }
        assert Tenants.withId('globex') { Nota.findByTexto('explicito') } != null
    }

    @Test
    void 'hasOne com filho multi-tenant: filho ausente vira null, cascade de save e delete'() {
        // o @TenantId do Hibernate 7 filtra também a carga por chave; no one-to-one inverso o filho ausente dava EntityFilterException
        assert datastore.ormXml.contains('<join-formula>(select min(grox_c.id) from ficha_anamnese grox_c where grox_c.ficha_id = id and grox_c.tenant_id = tenant_id)</join-formula>')
        Long semFilho = (Long) Tenants.withId('acme') { new Ficha(nome: 'sem').save(failOnError: true, flush: true).id }
        Long comFilho = (Long) Tenants.withId('acme') {
            def f = new Ficha(nome: 'com')
            f.anamnese = new FichaAnamnese(observacao: 'ok', ficha: f)
            f.save(failOnError: true, flush: true).id
        }
        Tenants.withId('acme') {
            assert Ficha.get(semFilho).anamnese == null
            assert Ficha.get(comFilho).anamnese.observacao == 'ok'
            assert Ficha.list(sort: 'nome')*.anamnese*.observacao == ['ok', null]
            assert Ficha.executeQuery('from Ficha f order by f.nome').size() == 2
            assert Ficha.withTransaction { FichaAnamnese.findByObservacao('ok').ficha.nome } == 'com'
        }
        Tenants.withId('globex') {
            assert Ficha.get(comFilho) == null && FichaAnamnese.count() == 0
        }
        Tenants.withId('acme') {
            // filho incluído depois, numa ficha já gravada (gerenciada)
            Ficha.withTransaction {
                def f = Ficha.get(semFilho)
                f.anamnese = new FichaAnamnese(observacao: 'depois', ficha: f)
                f.save(failOnError: true, flush: true)
            }
        }
        Tenants.withId('acme') {
            assert Ficha.get(semFilho).anamnese.observacao == 'depois'
            // delete do pai apaga o filho antes (a chave estrangeira está no filho)
            Ficha.withTransaction { Ficha.get(comFilho).delete(flush: true) }
            assert FichaAnamnese.count() == 1 && Ficha.count() == 1
            // pai destacado com filho novo: merge
            Ficha solta = Ficha.withTransaction { new Ficha(nome: 'solta').save(failOnError: true, flush: true) }
            solta.anamnese = new FichaAnamnese(observacao: 'merge', ficha: solta)
            Ficha.withTransaction { solta.save(failOnError: true, flush: true) }
            assert Ficha.withTransaction { Ficha.findByNome('solta').anamnese.observacao } == 'merge'
        }
    }

    @Test
    void 'withId, withCurrent, withoutId e currentId com o datastore no primeiro argumento, como no GORM'() {
        Tenants.withId(datastore, 'ds-acme') { new Nota(texto: 'ds-a').save(failOnError: true, flush: true) }
        Tenants.withId(Datastore, 'ds-globex') { new Nota(texto: 'ds-g').save(failOnError: true, flush: true) }
        Tenants.withId(datastore, 'ds-acme') {
            assert Tenants.currentId(datastore) == 'ds-acme'
            assert Nota.findByTexto('ds-a') != null
            assert Nota.findByTexto('ds-g') == null
            assert Tenants.withCurrent(datastore) { Tenants.currentId(Datastore) } == 'ds-acme'
        }
        // tenant Long, como o Tenant.id de um loop sobre os tenants (job)
        assert Tenants.withId(datastore, 7L) { Tenants.currentId() } != null
        Tenants.withoutId(datastore) {
            assert Nota.findAllByTextoLike('ds-%')*.tenantId.toSet() == ['ds-acme', 'ds-globex'] as Set
        }
    }

    @Test
    void 'filtro de tenant nao pode ser desligado pela API do hibernate-filter'() {
        Tenants.withId('acme') {
            assertThrows(IllegalArgumentException) { Nota.disableHibernateFilter('_tenantId') }
            assertThrows(IllegalArgumentException) { Nota.withoutHibernateFilter('_tenantId') { Nota.count() } }
        }
    }

    @Test
    void 'withId troca de sessao quando o tenant muda'() {
        Tenants.withId('acme') {
            Persistence.withSession {
                long acme = Nota.count()
                long globex = Tenants.withId('globex') { Nota.count() }
                assert Nota.count() == acme
                assert globex != acme || acme == 0
            }
        }
    }

    @Test
    void 'withCurrent antes da primeira consulta da requisicao usa a sessao dela'() {
        System.setProperty(SystemPropertyTenantResolver.PROPERTY, 'acme')
        try {
            Ficha.withTransaction {
                def f = new Ficha(nome: 'f-lazy')
                f.anamnese = new FichaAnamnese(observacao: 'ok', ficha: f)
                f.save(failOnError: true)
            }
            // "requisição": sessão preguiçosa, e um service @CurrentTenant faz a primeira consulta
            Persistence.withSessionIfAvailable {
                def a = Tenants.withCurrent { FichaAnamnese.findByObservacao('ok') }
                assert a.attached                 // antes: destacada (sessão própria, já fechada)
                assert a.ficha.nome == 'f-lazy'   // antes: LazyInitializationException na view
            }
            // tenant diferente do da requisição continua numa sessão própria
            Persistence.withSessionIfAvailable {
                FichaAnamnese.count()
                assert Tenants.withId('globex') { FichaAnamnese.count() } == 0
                assert FichaAnamnese.findByObservacao('ok')   // a sessão da requisição segue no tenant dela
            }
        } finally {
            // o banco é compartilhado pelos testes da classe
            Ficha.withTransaction { Ficha.findByNome('f-lazy')?.delete(flush: true) }
            System.clearProperty(SystemPropertyTenantResolver.PROPERTY)
        }
    }

    @Test
    void 'afterCommit do TransactionSynchronizationManager exclui em transacao nova no tenant'() {
        def (Long a, Long b, Long c) = Tenants.withId('sync') {
            [new Nota(texto: 'sa').save(failOnError: true).id, new Nota(texto: 'sb').save(failOnError: true).id,
             new Nota(texto: 'sc').save(failOnError: true).id]
        }
        assert !TransactionSynchronizationManager.synchronizationActive
        assertThrows(IllegalStateException) { TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {}) }

        // como o ExclusaoAposCommit da app: exclui outra entidade depois do commit, numa transação nova, no tenant
        List<String> eventos = []
        Tenants.withId('sync') {
            Nota.withTransaction {
                assert TransactionSynchronizationManager.synchronizationActive
                Nota.get(a).delete(flush: true)
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    void afterCommit() {
                        eventos << 'afterCommit'
                        Nota.withTransaction([propagationBehavior: TransactionDefinition.PROPAGATION_REQUIRES_NEW]) {
                            Tenants.withId('sync') { Nota.get(b)?.delete(flush: true) }
                        }
                    }

                    @Override
                    void afterCompletion(int status) { eventos << "afterCompletion:${status}".toString() }
                })
                assert Nota.get(b) != null
            }
        }
        assert eventos == ['afterCommit', 'afterCompletion:0']
        assert Tenants.withId('sync') { Nota.list()*.texto } == ['sc']

        // rollback: sem afterCommit
        eventos.clear()
        assertThrows(IllegalStateException) {
            Tenants.withId('sync') {
                Nota.withTransaction {
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override
                        void afterCommit() { eventos << 'afterCommit' }

                        @Override
                        void afterCompletion(int status) { eventos << "afterCompletion:${status}".toString() }
                    })
                    Nota.get(c).delete(flush: true)
                    throw new IllegalStateException('falha')
                }
            }
        }
        assert eventos == ['afterCompletion:1']
        assert Tenants.withId('sync') { Nota.get(c) } != null

        // REQUIRES_NEW grava mesmo com rollback da transação externa; REQUIRED participa dela
        assertThrows(IllegalStateException) {
            Tenants.withId('sync') {
                Nota.withTransaction {
                    Nota.withTransaction(propagationBehavior: TransactionDefinition.PROPAGATION_REQUIRES_NEW) {
                        Tenants.withId('sync') { new Nota(texto: 'nova').save(failOnError: true, flush: true) }
                    }
                    Nota.withTransaction(propagationBehavior: TransactionDefinition.PROPAGATION_REQUIRED) {
                        new Nota(texto: 'participa').save(failOnError: true, flush: true)
                    }
                    throw new IllegalStateException('falha')
                }
            }
        }
        assert Tenants.withId('sync') { Nota.list()*.texto.sort() } == ['nova', 'sc']

        // readOnly: alterações não vão ao banco; MANDATORY sem transação falha
        Tenants.withId('sync') {
            Nota.withTransaction(readOnly: true) { Nota.findByTexto('sc').texto = 'alterada' }
        }
        assert Tenants.withId('sync') { Nota.list()*.texto.sort() } == ['nova', 'sc']
        assertThrows(org.springframework.transaction.TransactionException) {
            Tenants.withId('sync') { Nota.withTransaction(propagationBehavior: TransactionDefinition.PROPAGATION_MANDATORY) { } }
        }
    }

    @Test
    void 'CurrentTenantHolder do GORM sobre Tenants'() {
        Tenants.withId('cth-a') { new Nota(texto: 'cth').save(failOnError: true) }
        Tenants.withId('cth-b') { new Nota(texto: 'cth').save(failOnError: true) }
        assert grails.gorm.multitenancy.CurrentTenantHolder.withTenant('cth-a') {
            [grails.gorm.multitenancy.CurrentTenantHolder.get(), Nota.countByTexto('cth')]
        } == ['cth-a', 1]
        // withoutTenant com ou sem o datastore: vê todos os tenants
        assert grails.gorm.multitenancy.CurrentTenantHolder.withoutTenant { Nota.countByTexto('cth') } == 2
        assert grails.gorm.multitenancy.CurrentTenantHolder.withoutTenant(new Object()) { Nota.countByTexto('cth') } == 2
    }
}
