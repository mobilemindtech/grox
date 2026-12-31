package org.grox

import grails.validation.ValidationException
import org.grox.core.Config
import org.grox.data.Datastore
import org.grox.data.Gorm
import org.grox.data.GormEntity
import org.grox.data.Persistence
import org.grox.i18n.MessageSource
import org.grox.testdomain.Autor
import org.grox.testdomain.Livro
import org.grox.testdomain.Situacao
import org.grox.testdomain.TipoVinculo
import org.grox.web.json.JsonSupport
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

import static org.junit.jupiter.api.Assertions.assertThrows

class GormTest {

    static Datastore datastore

    @BeforeAll
    static void start() {
        def config = new Config([dataSource: [url: 'jdbc:h2:mem:gormTest;DB_CLOSE_DELAY=-1', dbCreate: 'create-drop'],
                                 hibernate : [generate_statistics: true, flush: [mode: 'AUTO'], allow_update_outside_transaction: true]])
        datastore = new Datastore(config, [Autor, Livro, org.grox.testdomain.Etiquetado, org.grox.testdomain.Pasta, org.grox.testdomain.Rosto, org.grox.testdomain.Nariz, org.grox.testdomain.Produto, org.grox.testdomain.Carro, org.grox.testdomain.Motor, org.grox.testdomain.Evento,
                org.grox.testdomain.Pessoa, org.grox.testdomain.Endereco], GormTest.classLoader)
        Gorm.init(datastore)
    }

    @AfterAll
    static void stop() {
        Gorm.reset()
    }

    @BeforeEach
    void limpar() {
        Livro.executeUpdate('delete from Livro')
        Autor.executeUpdate('delete from Autor')
    }

    static class LeituraService {
        @grails.gorm.transactions.ReadOnly
        String exibir(Long id) {
            def a = Autor.get(id)
            a.nome = a.nome.toUpperCase()   // ajuste só para exibição
            a.nome
        }

        @grails.gorm.transactions.Transactional(readOnly = true)
        String exibirTx(Long id) { exibir(id) }

        @grails.gorm.transactions.Transactional
        void renomear(Long id, String nome) { Autor.get(id).nome = nome }
    }

    @Test
    void 'ReadOnly nao grava alteracoes feitas nas entidades'() {
        def target = new LeituraService()
        def proxy = (LeituraService) org.grox.service.ServiceProxies.create(LeituraService, target, false,
                org.grox.service.ServiceRegistry.interceptors(LeituraService, target), [])
        def marcas = org.grox.data.GormServiceInterceptor.marksOf(LeituraService, ['exibir', 'exibirTx', 'renomear'] as Set)
        assert marcas.keySet() == ['exibir', 'exibirTx', 'renomear'] as Set && marcas.findAll { it.value.readOnly }.keySet() == ['exibir', 'exibirTx'] as Set
        Long id = new Autor(nome: 'Ana').save(failOnError: true, flush: true).id
        Closure<String> noBanco = { Persistence.withNewSession { Autor.get(id).nome } }
        assert Persistence.withSession { proxy.exibir(id) } == 'ANA'
        assert noBanco() == 'Ana'   // antes: o commit fazia flush e gravava ANA
        assert Persistence.withSession { proxy.exibirTx(id) } == 'ANA' && noBanco() == 'Ana'
        Persistence.withSession { proxy.renomear(id, 'Bia') }
        assert noBanco() == 'Bia'
        // participando de uma transação de escrita, vale o modo dela (como no Spring)
        Autor.withTransaction { proxy.exibir(id) }
        assert noBanco() == 'BIA'
    }

    @Test
    void 'binding de hasMany por ids resolve as entidades e ajusta o belongsTo'() {
        def ana = new Autor(nome: 'Ana').save(failOnError: true, flush: true)
        // coleção vazia no construtor: pronta para o <<, e não null
        assert new Autor(nome: 'Vazio', livros: []).livros?.isEmpty()
        def ids = ['A', 'B', 'C'].collect { new Livro(titulo: it, autor: ana).save(failOnError: true, flush: true).id }
        def bia = new Autor(nome: 'Bia').save(failOnError: true, flush: true)
        // <g:select multiple name="livros">: lista de ids em texto (antes: Strings dentro do Set e o save quebrava)
        Autor.withTransaction {
            def b = Autor.get(bia.id)
            org.grox.data.binding.DataBinder.bind(b, [livros: [ids[0].toString(), ids[1].toString(), 'nao-e-id']])
            assert b.livros*.titulo.sort() == ['A', 'B'] && b.livros.every { it instanceof Livro && it.autor.is(b) }
            b.save(failOnError: true, flush: true)
        }
        assert Persistence.withNewSession { Livro.findAllByAutor(Autor.get(bia.id))*.titulo.sort() } == ['A', 'B']
        // JSON [{"id": n}] e um id só: a coleção existente é atualizada (removeFrom/addTo), não trocada
        Autor.withTransaction { status ->
            def b = Autor.get(bia.id)
            def colecao = b.livros
            org.grox.data.binding.DataBinder.bind(b, [livros: [[id: ids[1]], [id: ids[2]]]])
            assert b.livros.is(colecao) && b.livros*.titulo.sort() == ['B', 'C']
            org.grox.data.binding.DataBinder.bind(b, [livros: ids[2].toString()])
            assert b.livros*.titulo == ['C']
            status.setRollbackOnly()   // o A e o B ficariam sem autor (belongsTo obrigatório)
        }
    }

    @Test
    void 'binding de mapa aninhado de domain vincula as demais chaves pela lista branca da classe dela'() {
        def ana = new Autor(nome: 'Ana').save(failOnError: true, flush: true)
        def bia = new Autor(nome: 'Bia').save(failOnError: true, flush: true)
        Date criado = Persistence.withNewSession { Autor.get(ana.id).dateCreated }
        def bind = org.grox.data.binding.DataBinder.&bind
        Autor.withTransaction { status ->
            def livro = new Livro(titulo: 'Groovy', autor: Autor.get(bia.id))
            // {"autor": {"id": ana, "nome": ...}}: associa a Ana e muda o nome dela; dateCreated, version e id ficam de fora
            bind(livro, [titulo: 'Groovy 6', autor: [id: ana.id.toString(), nome: 'Ana Maria', dateCreated: '2000-01-01', version: 99]])
            assert livro.titulo == 'Groovy 6' && livro.autor.id == ana.id && livro.autor.nome == 'Ana Maria'
            assert livro.autor.dateCreated == criado && !livro.autor.hasErrors()
            // grupo.id=&grupo.nome=x (params): id vazio desassocia
            bind(livro, [autor: [id: '', nome: 'x']])
            assert livro.autor == null
            // sem id: vincula numa nova (ou na já associada)
            bind(livro, [autor: [nome: 'Caio', idade: '30']])
            assert livro.autor.id == null && livro.autor.nome == 'Caio' && livro.autor.idade == 30
            def nova = livro.autor
            bind(livro, [autor: [email: 'caio@x.com']])
            assert livro.autor.is(nova) && livro.autor.email == 'caio@x.com' && livro.autor.nome == 'Caio'
            // id que não existe: como no Grails, as chaves vão para a já associada (o id não é vinculado)
            livro.autor = Autor.get(bia.id)
            bind(livro, [autor: [id: '999999']])
            assert livro.autor.id == bia.id && livro.autor.nome == 'Bia'
            // include/exclude com caminho: autor.nome sim, autor.idade não
            bind(livro, [autor: [id: ana.id, nome: 'Ana', idade: '41']], [include: ['autor.nome']])
            assert livro.autor.id == ana.id && livro.autor.nome == 'Ana' && livro.autor.idade == null
            bind(livro, [autor: [id: ana.id, nome: 'Outra', idade: '42']], [exclude: ['autor.nome']])
            assert livro.autor.nome == 'Ana' && livro.autor.idade == 42
            // include só da associação: a lista branca da classe aninhada
            bind(livro, [titulo: 'nao', autor: [id: ana.id, nome: 'Ana B', dateCreated: '2000-01-01']], [include: ['autor']])
            assert livro.titulo == 'Groovy 6' && livro.autor.nome == 'Ana B' && livro.autor.dateCreated == criado
            // formulário: autor.id e autor.nome nos params (chaves com ponto)
            def params = new org.grox.http.GroxParams()
            params.putAll(['autor.id': bia.id.toString(), 'autor.nome': 'Bia Lima'])
            bind(livro, params)
            assert livro.autor.id == bia.id && livro.autor.nome == 'Bia Lima'
            // erro de conversão fica no objeto aninhado, como no Grails
            bind(livro, [autor: [id: ana.id, idade: 'abc']])
            assert livro.autor.errors.getFieldError('idade') != null
            status.setRollbackOnly()
        }
    }

    @Test
    void 'save so com a colecao alterada conta como alteracao, e sem alteracao nao'() {
        Long id = new Autor(nome: 'Ana').save(failOnError: true, flush: true).id
        Closure versao = { Persistence.withNewSession { Autor.get(id).version } }
        def v0 = versao()
        Autor.withTransaction { Autor.get(id).save(failOnError: true) }
        assert versao() == v0
        Autor.withTransaction {
            def a = Autor.get(id)
            a.addToLivros(new Livro(titulo: 'A'))
            assert org.grox.data.GormInstanceApi.changed(Persistence.currentSession(), a)
            a.save(failOnError: true)
        }
        Autor.withTransaction {
            def a = Autor.get(id)
            a.livros.size()   // só carregar a coleção não conta
            assert !org.grox.data.GormInstanceApi.changed(Persistence.currentSession(), a)
        }
    }

    @Test
    void 'read e somente leitura ate o save'() {
        def ana = new Autor(nome: 'Ana').save(failOnError: true, flush: true)
        def bia = new Autor(nome: 'Bia').save(failOnError: true, flush: true)
        Long id = new Livro(titulo: 'A', autor: ana).save(failOnError: true, flush: true).id
        Closure noBanco = { Persistence.withNewSession { Livro.get(id).with { [it.titulo, it.autor.nome] } } }
        // sem save(): nem o commit nem o fim da requisição gravam
        Livro.withTransaction { Livro.read(id).titulo = 'perdido' }
        Persistence.withRequestSession { Livro.read(id).titulo = 'perdido'; Persistence.flushRequest() }
        assert noBanco() == ['A', 'Ana']
        // com save(), grava, sabe o que mudou e a instância continua na sessão
        Persistence.withRequestSession {
            def l = Livro.read(id)
            l.titulo = 'B'
            l.autor = Autor.get(bia.id)
            assert l.save(failOnError: true).is(l) && l.attached
            l.titulo = 'C'
            assert l.getPersistentValue('titulo') == 'B'
            Persistence.flushRequest()
        }
        assert noBanco() == ['C', 'Bia']
        // a coleção de quem foi lido com read() aceita item novo: só os campos são somente leitura
        Persistence.withRequestSession {
            def a = Autor.read(ana.id)
            a.nome = 'perdido'
            a.livros.size()
            def novo = new Livro(titulo: 'Novo')
            a.addToLivros(novo)
            novo.save(failOnError: true)
            Persistence.flushRequest()
        }
        assert Persistence.withNewSession { [Autor.get(ana.id).nome, Livro.findByTitulo('Novo')?.autor?.id] } == ['Ana', ana.id]
        // já carregada para alteração, continua modificável
        Livro.withTransaction { def l = Livro.get(id); assert Livro.read(id).is(l); l.titulo = 'D' }
        assert noBanco() == ['D', 'Bia']
        // read() e save() sem alteração contam como alteração, como no GORM
        Long ev = org.grox.testdomain.Evento.withTransaction { new org.grox.testdomain.Evento(nome: 'a').save(failOnError: true).id }
        org.grox.testdomain.Evento.chamadas.clear()
        org.grox.testdomain.Evento.withTransaction { org.grox.testdomain.Evento.read(ev).save(failOnError: true) }
        assert org.grox.testdomain.Evento.chamadas.count('beforeUpdate') == 1 && org.grox.testdomain.Evento.chamadas.contains('afterUpdate')
        org.grox.testdomain.Evento.withTransaction { org.grox.testdomain.Evento.get(ev).delete() }
        assert Livro.read(-1L) == null && Livro.read(null) == null
    }

    static class Filtro {
        List<Integer> numeros
        List<FiltroItem> itens
    }

    static class FiltroItem {
        String nome
    }

    @Test
    void 'binding de campos indexados'() {
        def ana = new Autor(nome: 'Ana').save(failOnError: true, flush: true)
        def ids = ['A', 'B'].collect { new Livro(titulo: it, autor: ana).save(failOnError: true, flush: true).id }
        // <g:textField name="livros[${i}].titulo">: com id atualiza, sem id cria, e o que não veio fica
        def params = new org.grox.http.GroxParams()
        int i = 1
        params["livros[${i}].titulo"] = 'Novo'
        params['livros[0].id'] = ids[0].toString()
        params['livros[0].titulo'] = 'A2'
        params['livros[99999].titulo'] = 'índice do cliente fora do limite'
        Autor.withTransaction {
            def a = Autor.get(ana.id)
            a.properties = params
            assert a.livros*.titulo.sort() == ['A2', 'B', 'Novo'] && a.livros.every { it.autor.is(a) }
            a.save(failOnError: true, flush: true)
        }
        assert Persistence.withNewSession { Livro.findAllByAutor(Autor.get(ana.id))*.titulo.sort() } == ['A2', 'B', 'Novo']
        assert new Autor(['nome': 'Bia', 'livros[0].titulo': 'X']).livros*.titulo == ['X']
        // objeto comum (command object): o tipo do item vem do genérico
        def f = org.grox.data.binding.DataBinder.bind(new Filtro(), ['numeros[1]': '8', 'numeros[0]': '7', 'itens[0].nome': 'n'])
        assert f.numeros == [7, 8] && f.itens*.nome == ['n']
    }

    @Test
    void 'hibernate flush mode AUTO: o fim da requisicao grava o que mudou sem save'() {
        Long id = new Autor(nome: 'Ana').save(failOnError: true, flush: true).id
        Persistence.withRequestSession {
            def a = Autor.get(id)
            a.nome = 'Ana 2'
            a.save(failOnError: true)
            a.nome = 'Ana 3'
            a.addToLivros(new Livro(titulo: 'depois do save'))   // sem outro save()
            Persistence.flushRequest()
        }
        assert Persistence.withNewSession { Autor.get(id).with { [it.nome, it.livros*.titulo] } } == ['Ana 3', ['depois do save']]
        // a entidade que não passou na validação continua fora
        Persistence.withRequestSession {
            def a = Autor.get(id)
            a.nome = null
            assert !a.save()
            Persistence.flushRequest()
        }
        // sem o flush (action que lançou exceção), nada é gravado
        Persistence.withRequestSession { Autor.get(id).nome = 'perdido' }
        assert Persistence.withNewSession { Autor.get(id).nome } == 'Ana 3'
    }

    @Test
    void 'binding de hasMany com mapas atualiza os existentes e cria os novos'() {
        def ana = new Autor(nome: 'Ana').save(failOnError: true, flush: true)
        def ids = ['A', 'B'].collect { new Livro(titulo: it, autor: ana).save(failOnError: true, flush: true).id }
        Autor.withTransaction {
            def a = Autor.get(ana.id)
            org.grox.data.binding.DataBinder.bind(a, [livros: [[id: ids[0], titulo: 'A2'], [id: ids[1]], [titulo: 'Novo 1'], [titulo: 'Novo 2']]])
            assert a.livros*.titulo.sort() == ['A2', 'B', 'Novo 1', 'Novo 2'] && a.livros.every { it.autor.is(a) }
            a.save(failOnError: true, flush: true)
        }
        assert Persistence.withNewSession { Livro.findAllByAutor(Autor.get(ana.id))*.titulo.sort() } == ['A2', 'B', 'Novo 1', 'Novo 2']
    }

    @Test
    void 'violacao de restricao do banco vira DataIntegrityViolationException em todos os caminhos'() {
        def ana = new Autor(nome: 'Ana', email: 'ana@x.com').save(failOnError: true, flush: true)
        new Livro(titulo: 'Groovy', autor: ana).save(failOnError: true, flush: true)
        new Autor(nome: 'Bia', email: 'bia@x.com').save(failOnError: true, flush: true)
        // HQL: chave estrangeira
        assertThrows(org.springframework.dao.DataIntegrityViolationException) { Autor.executeUpdate('delete from Autor') }
        // save sem validação: o INSERT (id IDENTITY) sai no persist; antes vinha a ConstraintViolationException do Hibernate
        assertThrows(org.springframework.dao.DataIntegrityViolationException) {
            Autor.withTransaction { new Autor(nome: 'Dup', email: 'ana@x.com').save(validate: false) }
        }
        // alteração por dirty checking: o UPDATE sai no commit
        assertThrows(org.springframework.dao.DataIntegrityViolationException) {
            Autor.withTransaction { Autor.findByNome('Bia').email = 'ana@x.com' }
        }
        assert Persistence.withNewSession { Autor.findByNome('Bia').email } == 'bia@x.com'
    }

    @Test
    void 'transacao participante que falha desfaz a externa inteira, como no Spring'() {
        Closure<List<String>> nomes = { Persistence.withNewSession { Autor.list()*.nome.sort() } }
        // exceção capturada numa participante: antes, a externa fazia commit do que a interna gravou
        def e = assertThrows(org.springframework.transaction.UnexpectedRollbackException) {
            Autor.withTransaction {
                new Autor(nome: 'Externo').save(failOnError: true)
                try {
                    Autor.withTransaction {
                        new Autor(nome: 'Interno').save(failOnError: true, flush: true)
                        throw new IllegalStateException('falhou')
                    }
                } catch (IllegalStateException ignored) {
                }
            }
        }
        assert e.message.contains('rollback-only') && nomes() == []
        // setRollbackOnly() na participante: também desfaz tudo e avisa
        assertThrows(org.springframework.transaction.UnexpectedRollbackException) {
            Autor.withTransaction {
                new Autor(nome: 'Externo').save(failOnError: true)
                Autor.withTransaction { status -> status.setRollbackOnly() }
            }
        }
        assert nomes() == []
        // setRollbackOnly() na própria externa: rollback sem exceção
        Autor.withTransaction { status ->
            new Autor(nome: 'Externo').save(failOnError: true)
            status.setRollbackOnly()
        }
        assert nomes() == []
        // exceção que sai da externa: rollback e a exceção original
        assertThrows(IllegalArgumentException) {
            Autor.withTransaction {
                new Autor(nome: 'Externo').save(failOnError: true)
                Autor.withTransaction { throw new IllegalArgumentException('x') }
            }
        }
        assert nomes() == []
        // sem falha: commit das duas
        Autor.withTransaction {
            new Autor(nome: 'Externo').save(failOnError: true)
            Autor.withTransaction { new Autor(nome: 'Interno').save(failOnError: true) }
        }
        assert nomes() == ['Externo', 'Interno']
    }

    @Test
    void 'hasMany de valores simples com os nomes do GORM'() {
        def e = new org.grox.testdomain.Etiquetado(nome: 'x', tags: ['b', 'a'], numeros: [3, 1] as Set)
        e.addToTags('c')
        e.save(failOnError: true, flush: true)
        org.grox.testdomain.Etiquetado.withNewSession {
            def lido = org.grox.testdomain.Etiquetado.get(e.id)
            assert lido.tags == ['b', 'a', 'c'] && lido.numeros == [1, 3] as Set
            assert org.grox.data.DomainJson.entity(lido).tags == ['b', 'a', 'c']
        }
        // tabela <dono>_<prop>, <dono>_id, <prop>_<classe> e <prop>_idx, como o GORM grava
        def cols = org.grox.testdomain.Etiquetado.withNewSession { s ->
            s.createNativeQuery("select column_name from information_schema.columns where lower(table_name) = 'etiquetado_tags'").list()*.toString()*.toLowerCase()
        }
        assert cols.toSet() == ['etiquetado_id', 'tags_java_lang_string', 'tags_idx'] as Set
    }

    @Test
    void 'hasMany de enum grava numa coluna com o nome do enum, como o GORM'() {
        def e = new org.grox.testdomain.Etiquetado(nome: 'enum')
        e.addToTiposVinculo(TipoVinculo.ALUNO)
        e.addToTiposVinculo(TipoVinculo.PROFESSOR)
        e.save(failOnError: true, flush: true)
        org.grox.testdomain.Etiquetado.withNewSession { s ->
            assert org.grox.testdomain.Etiquetado.get(e.id).tiposVinculo == [TipoVinculo.ALUNO, TipoVinculo.PROFESSOR] as Set
            def valores = s.createNativeQuery('select tipo_vinculo from etiquetado_tipos_vinculo where etiquetado_id = :id').setParameter('id', e.id).list()
            assert valores*.toString().toSet() == ['ALUNO', 'PROFESSOR'] as Set
        }
    }

    @Test
    void 'lista com associacao lazy nao faz uma consulta por linha'() {
        (1..5).each { new Livro(titulo: "Livro ${it}", autor: autor("Autor ${it}")).save(failOnError: true, flush: true) }
        def stats = datastore.sessionFactory.statistics
        Livro.withNewSession {
            stats.clear()
            List<String> nomes = Livro.list(sort: 'titulo')*.autor*.nome
            assert nomes == (1..5).collect { "Autor ${it}".toString() }
            // livros + autores em lote (default_batch_fetch_size), e não 1 + 5
            assert stats.prepareStatementCount == 2
        }
    }

    @Test
    void 'finder com Boolean, numero ou enum numa propriedade String converte para texto, como o GORM'() {
        Autor.withNewTransaction {
            autor('true')
            autor('42')
            autor('DAYS')
        }
        Autor.withNewSession {
            assert Autor.findAllByNome(true)*.nome == ['true']
            assert Autor.findByNome(42)?.nome == '42'
            assert Autor.countByNome(java.util.concurrent.TimeUnit.DAYS) == 1
            assert Autor.findAllByNomeInList([true, 42])*.nome.sort() == ['42', 'true']
            assert Autor.where { nome == true }.list()*.nome == ['true']
        }
    }

    static Autor autor(String nome, Integer idade = null, String email = null) {
        (Autor) new Autor(nome: nome, idade: idade, email: email).save(failOnError: true)
    }

    @Test
    void 'AST adiciona trait, id, version, colecoes, referencias e construtor com binding'() {
        assert GormEntity.isAssignableFrom(Autor)
        assert Autor.getMethod('getId').returnType == Long
        assert Autor.getMethod('getVersion').returnType == Long
        assert Autor.getMethod('getLivros').returnType == Set
        assert Livro.getMethod('getAutor').returnType == Autor
        def a = new Autor(nome: '  Ana  ', idade: '30', desconhecida: 'x', id: 99)
        assert a.nome == 'Ana' && a.idade == 30 && a.id == null
    }

    @Test
    void 'orm xml gerado'() {
        String xml = datastore.ormXml
        assert xml.contains('<entity class="org.grox.testdomain.Autor" name="Autor" access="FIELD" metadata-complete="true">')
        assert xml.contains('<basic name="nome" optional="false"><column nullable="false" length="50"/></basic>')
        assert xml.contains('<basic name="situacao" optional="false"><column nullable="false"/><enumerated>STRING</enumerated></basic>')
        assert xml.contains('<one-to-many name="livros" target-entity="org.grox.testdomain.Livro" fetch="LAZY" mapped-by="autor" orphan-removal="true">')
        assert xml.contains('<many-to-one name="autor" target-entity="org.grox.testdomain.Autor" fetch="LAZY" optional="false">')
    }

    @Test
    void 'save, get, count, list com ordenacao e paginacao, timestamps e version'() {
        Autor carla = autor('Carla', 40)
        autor('Ana', 30)
        autor('Bruno', 20)
        assert carla.id && carla.dateCreated && carla.lastUpdated && carla.version == 0
        assert Autor.count() == 3
        assert Autor.list()*.nome == ['Ana', 'Bruno', 'Carla']
        assert Autor.list(sort: 'idade', order: 'desc', max: 2)*.nome == ['Carla', 'Ana']
        assert Autor.list(max: 1, offset: 1)*.nome == ['Bruno']
        assert Autor.list(sort: 'naoExiste')*.nome == ['Ana', 'Bruno', 'Carla']
        assert Autor.get(carla.id).nome == 'Carla'
        assert Autor.get(carla.id.toString()).nome == 'Carla'
        assert Autor.get('abc') == null && Autor.get(null) == null
        assert Autor.exists(carla.id) && !Autor.exists(-1L)
        assert Autor.first().nome == 'Carla' && Autor.last('nome').nome == 'Carla'
        assert Autor.getAll([carla.id])*.nome == ['Carla']

        Autor.withTransaction {
            def c = Autor.get(carla.id)
            c.idade = 41
            c.save()
        }
        assert Autor.get(carla.id).idade == 41
        assert Autor.get(carla.id).version == 1
    }

    @Test
    void 'validacao: constraints, padrao nullable false, unique, validator e mensagens'() {
        def invalido = new Autor(nome: 'A', email: 'x', idade: -1)
        assert !invalido.validate()
        assert invalido.errors.errorCount == 3
        assert invalido.errors.getFieldError('nome').codes == ['org.grox.testdomain.Autor.nome.size.toosmall', 'autor.nome.size.toosmall', 'default.invalid.size.message']
        assert invalido.errors.hasFieldErrors('email') && invalido.errors.hasFieldErrors('idade')
        assert invalido.save() == null && Autor.count() == 0
        assertThrows(ValidationException) { invalido.save(failOnError: true) }

        def messages = new MessageSource(GormTest.classLoader, 'messages', Locale.forLanguageTag('pt-BR'))
        assert messages.getMessage(invalido.errors.getFieldError('idade'), null) ==
                'O campo [idade] da classe [Autor] com o valor [-1] é menor que o valor mínimo [0]'
        assert messages.getMessage(invalido.errors.getFieldError('email'), Locale.ENGLISH) ==
                'Property [email] of class [Autor] with value [x] is not a valid e-mail address'

        autor('Ana', 30, 'ana@x.com')
        def duplicado = new Autor(nome: 'Outra', email: 'ana@x.com')
        assert !duplicado.validate() && duplicado.errors.getFieldError('email').code == 'default.not.unique.message'
        def a = Autor.findByEmail('ana@x.com')
        assert a.validate()

        // save inválido numa transação não grava as alterações da entidade gerenciada
        Autor.withTransaction {
            def managed = Autor.findByEmail('ana@x.com')
            managed.nome = 'X'
            assert managed.save() == null
        }
        assert Autor.findByEmail('ana@x.com').nome == 'Ana'
        Autor.withTransaction {
            def managed = Autor.findByEmail('ana@x.com')
            managed.nome = 'X'
            assert managed.save() == null
            managed.nome = 'Ana Maria'
            assert managed.save() != null
        }
        assert Autor.findByEmail('ana@x.com').nome == 'Ana Maria'

        def semTitulo = new Livro(autor: a)
        assert !semTitulo.validate()
        assert semTitulo.errors.getFieldError('titulo').code == 'default.null.message'
        def proibido = new Livro(titulo: 'Xis', autor: a)
        assert !proibido.validate()
        assert proibido.errors.getFieldError('titulo').codes.contains('livro.titulo.proibido')
    }

    @Test
    void 'dynamic finders'() {
        autor('Ana', 30, 'ana@x.com')
        autor('Bruno', 17)
        autor('Carla', 45)
        autor('anabela', null)
        assert Autor.findByNome('Bruno').idade == 17
        assert Autor.findByNome('Ninguém') == null
        assert Autor.findAllByIdadeGreaterThan(18)*.nome.sort() == ['Ana', 'Carla']
        assert Autor.findAllByIdadeGreaterThan('18')*.nome.sort() == ['Ana', 'Carla']
        assert Autor.findByNomeAndIdade('Ana', 30).email == 'ana@x.com'
        assert Autor.findAllByNomeOrIdade('Bruno', 45)*.nome.sort() == ['Bruno', 'Carla']
        assert Autor.findAllByNomeLike('Ana%')*.nome == ['Ana']
        assert Autor.findAllByNomeIlike('ana%')*.nome.sort() == ['Ana', 'anabela']
        assert Autor.findAllByNomeInList(['Ana', 'Carla'])*.nome.sort() == ['Ana', 'Carla']
        assert Autor.findAllByIdadeBetween(18, 40)*.nome == ['Ana']
        assert Autor.findAllByIdadeInRange(10..20)*.nome == ['Bruno']
        assert Autor.findAllByIdadeIsNull()*.nome == ['anabela']
        assert Autor.findAllByEmailIsNotNull()*.nome == ['Ana']
        assert Autor.findAllByIdadeLessThanEquals(30, [sort: 'idade', order: 'desc'])*.nome == ['Ana', 'Bruno']
        assert Autor.findAllByIdadeIsNotNull([max: 1, sort: 'nome'])*.nome == ['Ana']
        assert Autor.countByIdadeGreaterThanEquals(30) == 2
        assert Autor.listOrderByIdade(order: 'desc')*.nome.take(1) == ['Carla']
        assert Autor.findWhere(nome: 'Carla', idade: 45).nome == 'Carla'
        assert Autor.findAllWhere(idade: null)*.nome == ['anabela']
        assertThrows(MissingMethodException) { Autor.findByNaoExiste('x') }
        assertThrows(MissingMethodException) { Autor.metodoQualquer() }
    }

    @Test
    void 'currentUser com principal sem id: pelo username, e null se nao existir'() {
        def autor = new Autor(nome: 'ana').save(failOnError: true, flush: true)
        def filtro = new org.grox.security.SecurityFilter(org.grox.security.SecurityConfig.from(
                new Config([grails: [plugin: [springsecurity: [userLookup: [usernamePropertyName: 'nome']]]]])))
        def service = new grails.plugin.springsecurity.SpringSecurityService(securityFilter: filtro, userClass: Autor)
        Closure<Object> atual = { Map principal ->
            org.grox.security.SecurityContextHolder.with(new org.grox.security.Authentication(
                    principal: new org.grox.security.GroxUser(principal))) { service.currentUser }
        }
        assert atual(username: 'ana', id: autor.id).id == autor.id
        assert atual(username: 'ana').id == autor.id
        assert atual(username: 'funcionario') == null
        service.userClass = null
        assert atual(username: 'funcionario').username == 'funcionario'
    }

    @Test
    void 'autorId: id da associacao sem carregar o proxy'() {
        def ana = new Autor(nome: 'Ana').save(failOnError: true, flush: true)
        Long id = new Livro(titulo: 'A', autor: ana).save(failOnError: true, flush: true).id
        Persistence.withNewSession {
            def livro = Livro.get(id)
            assert livro.autorId == ana.id && !org.hibernate.Hibernate.isInitialized(livro.autor)
        }
        assert new Livro(autor: ana).autorId == ana.id && new Livro().autorId == null
        assertThrows(MissingPropertyException) { new Livro().tituloId }
        assertThrows(MissingPropertyException) { ana.livrosId }
        assertThrows(MissingPropertyException) { ana.naoExiste }
    }

    @Test
    void 'saveAll, gormPersistentEntity e table name'() {
        def ids = Autor.saveAll(new Autor(nome: 'Um'), new Autor(nome: 'Dois'))
        assert ids.size() == 2 && ids.every { it != null }
        assert Autor.getAll(ids)*.nome == ['Um', 'Dois']
        def comInvalido = Autor.saveAll([new Autor(nome: 'Três'), new Autor()])
        assert comInvalido[0] != null && comInvalido[1] == null
        assert Autor.count() == 3

        assert Autor.gormPersistentEntity.name == Autor.name
        assert new Autor().class.gormPersistentEntity.persistentPropertyNames.contains('nome')

        def nomeada = org.grox.data.MappingDsl.evaluate { table name: '`user`' }
        assert nomeada.settings.table == '`user`' && nomeada.columns.isEmpty()
        assert org.grox.data.MappingDsl.evaluate { table 'pessoas' }.settings.table == 'pessoas'
    }

    @Test
    void 'modelo de mapeamento do GORM (PersistentEntity, associacoes)'() {
        def ctx = datastore.mappingContext
        assert datastore instanceof org.grails.orm.hibernate.HibernateDatastore
        def autor = ctx.getPersistentEntity(Autor.name)
        assert autor.javaClass == Autor && autor.identity.name == 'id' && !('id' in autor.persistentPropertyNames)
        assert ['nome', 'email', 'idade', 'ativo', 'livros'].every { it in autor.persistentPropertyNames }
        def livros = autor.getPropertyByName('livros')
        assert livros instanceof org.grails.datastore.mapping.model.types.OneToMany
        assert livros.owningSide && livros.bidirectional && livros.associatedEntity.javaClass == Livro
        def dono = ctx.getPersistentEntity(Livro.name).getPropertyByName('autor')
        assert dono instanceof org.grails.datastore.mapping.model.types.ManyToOne && !dono.owningSide && dono.bidirectional
        assert ctx.getPersistentEntity(Livro.name).getPropertyByName('titulo') instanceof org.grails.datastore.mapping.model.types.Simple
        assert ctx.getPersistentEntity('nao.Existe') == null
    }

    @Test
    void 'hasMany unidirecional e auto-referente com a tabela de juncao do GORM'() {
        def d = datastore.domains[org.grox.testdomain.Pasta]
        def rel = d.persistentProperties.relacionadas
        assert rel.kind == org.grox.data.DomainProperty.Kind.ONE_TO_MANY && rel.mappedBy == null
        assert [rel.joinTable, rel.joinColumn, rel.inverseJoinColumn] == ['pasta_pasta', 'pasta_relacionadas_id', 'pasta_id']
        // Livro pertence a Autor, não a Pasta: unidirecional também
        assert d.persistentProperties.livros.joinTable == 'pasta_livro'
        Livro.withTransaction {
            def filha = new org.grox.testdomain.Pasta(nome: 'filha').save(failOnError: true)
            def mae = new org.grox.testdomain.Pasta(nome: 'mae')
            mae.addToRelacionadas(filha)
            mae.save(failOnError: true, flush: true)
        }
        Livro.withTransaction {
            assert org.grox.testdomain.Pasta.findByNome('mae').relacionadas*.nome == ['filha']
            def linhas = org.grox.testdomain.Pasta.withSession { s -> s.createNativeQuery('select count(*) from pasta_pasta').singleResult }
            assert linhas == 1
        }
    }

    @Test
    void 'createSQLQuery do Hibernate 5 vira createNativeQuery'() {
        Livro.withTransaction {
            new org.grox.testdomain.Pasta(nome: 'sql nativo').save(failOnError: true, flush: true)
            String coluna = 'nome'
            // GString, setParameter e list(), como nas apps Grails; várias colunas vêm como Object[]
            def linhas = org.grox.testdomain.Pasta.withSession { s ->
                s.createSQLQuery("select ${coluna}, 1 from pasta where nome = :n").setParameter('n', 'sql nativo').list()
            }
            assert linhas.size() == 1 && (linhas[0] as List) == ['sql nativo', 1]
        }
    }

    @Test
    void 'hasOne: one-to-one com a chave estrangeira no filho'() {
        def r = datastore.domains[org.grox.testdomain.Rosto].persistentProperties.nariz
        assert r.kind == org.grox.data.DomainProperty.Kind.ONE_TO_ONE && r.mappedBy == 'rosto' && r.cascadeAll
        def n = datastore.domains[org.grox.testdomain.Nariz].persistentProperties.rosto
        assert n.kind == org.grox.data.DomainProperty.Kind.ONE_TO_ONE && !n.mappedBy
        def id = Livro.withTransaction {
            def rosto = new org.grox.testdomain.Rosto(nome: 'r1')
            rosto.nariz = new org.grox.testdomain.Nariz(formato: 'reto', rosto: rosto)
            rosto.save(failOnError: true, flush: true).id
        }
        Livro.withTransaction {
            def rosto = org.grox.testdomain.Rosto.get(id)
            assert rosto.nariz.formato == 'reto' && rosto.nariz.rosto.is(rosto)
            def col = org.grox.testdomain.Rosto.withSession { s -> s.createNativeQuery('select rosto_id from nariz').singleResult }
            assert col == id
        }
        assert new org.grox.testdomain.Rosto(nome: 'sem') instanceof Object && org.grox.testdomain.Rosto.withTransaction { new org.grox.testdomain.Rosto(nome: 'sem nariz').save(flush: true) } != null
        def pe = datastore.mappingContext.getPersistentEntity(org.grox.testdomain.Rosto.name).getPropertyByName('nariz')
        assert pe instanceof org.grails.datastore.mapping.model.types.OneToOne && pe.owningSide
    }

    @Test
    void 'one-to-one sem hasOne: chave no dono e belongsTo do filho como inverso'() {
        def m = datastore.domains[org.grox.testdomain.Carro].persistentProperties.motor
        assert m.kind == org.grox.data.DomainProperty.Kind.MANY_TO_ONE && m.cascadeAll
        def c = datastore.domains[org.grox.testdomain.Motor].persistentProperties.carro
        assert c.kind == org.grox.data.DomainProperty.Kind.ONE_TO_ONE && c.mappedBy == 'motor' && !c.cascadeAll
        def id = Livro.withTransaction {
            def carro = new org.grox.testdomain.Carro(modelo: 'fusca')
            carro.motor = new org.grox.testdomain.Motor(serie: 'm1', carro: carro)
            carro.save(failOnError: true, flush: true).id
        }
        Livro.withTransaction {
            def motor = org.grox.testdomain.Motor.findBySerie('m1')
            assert motor.carro.id == id && motor.carro.motor.is(motor)
            def cols = org.grox.testdomain.Motor.withSession { s ->
                s.createNativeQuery("select column_name from information_schema.columns where lower(table_name) = 'motor'").resultList*.toString()*.toLowerCase()
            }
            assert !('carro_id' in cols)
            assert org.grox.testdomain.Carro.withSession { s -> s.createNativeQuery('select motor_id from carro').singleResult } == motor.id
        }
        def pe = datastore.mappingContext.getPersistentEntity(org.grox.testdomain.Motor.name).getPropertyByName('carro')
        assert pe instanceof org.grails.datastore.mapping.model.types.OneToOne && !pe.owningSide
    }

    @Test
    void 'consulta dentro dos eventos after nao faz flush da sessao, como no GORM'() {
        def E = org.grox.testdomain.Evento
        def modos = []
        def consultar = { ev ->
            modos << Persistence.currentSession().hibernateFlushMode
            // antes: no afterInsert com id IDENTITY o auto flush falhava com "null identifier"
            assert E.findByNome('inexistente') == null
        }
        // salvar a própria entidade no afterInsert também não pode falhar, e a alteração vai no flush seguinte
        def consultarESalvar = { ev ->
            consultar(ev)
            ev.nome = 'alterado no afterInsert'
            assert ev.save()
        }
        E.extra = [afterInsert: consultarESalvar, afterUpdate: consultar, afterDelete: { ev -> E.findByNome('inexistente') }]
        try {
            Long id = E.withTransaction { new org.grox.testdomain.Evento(nome: 'consulta').save(failOnError: true).id }
            assert id != null
            assert modos.first() == org.hibernate.FlushMode.MANUAL
            assert Persistence.withNewSession { E.get(id).nome } == 'alterado no afterInsert'
            modos.clear()
            E.withTransaction {
                E.get(id).nome = 'consulta 2'
                Persistence.currentSession().flush()
                // fora do evento, o modo da sessão volta a ser o anterior
                assert Persistence.currentSession().hibernateFlushMode == org.hibernate.FlushMode.AUTO
            }
            assert modos == [org.hibernate.FlushMode.MANUAL]
            assert Persistence.withNewSession { E.get(id).nome } == 'consulta 2'
            E.withTransaction { E.get(id).delete() }
            assert Persistence.withNewSession { E.get(id) } == null
        } finally {
            E.extra = [:]
        }
    }

    @Test
    void 'eventos de domain: before no flush sem save, after e beforeValidate, sem disparo duplo'() {
        def E = org.grox.testdomain.Evento
        E.chamadas.clear()
        Long id = E.withTransaction { new org.grox.testdomain.Evento(nome: 'a').save(failOnError: true).id }
        assert E.chamadas == ['beforeInsert', 'beforeValidate', 'afterInsert']
        Date criado = Persistence.withNewSession { E.get(id).lastUpdated }

        // alteração só por dirty checking: antes, nenhum evento (nem lastUpdated, nem @Listener/audit log)
        E.chamadas.clear()
        Thread.sleep(5)
        E.withTransaction { E.get(id).nome = 'b' }
        assert E.chamadas == ['afterLoad', 'beforeUpdate', 'afterUpdate']
        def gravado = Persistence.withNewSession { E.get(id) }
        assert gravado.nome == 'b' && gravado.marca == 'alterado em beforeUpdate' && gravado.lastUpdated.after(criado)

        // com save(): beforeUpdate uma vez só (o save já disparou; o flush não repete)
        E.chamadas.clear()
        E.withTransaction {
            def e = E.get(id)
            e.nome = 'c'
            e.save(failOnError: true)
        }
        assert E.chamadas.count('beforeUpdate') == 1 && E.chamadas.contains('afterUpdate')

        // save() sem alteração: nenhum evento de update, e nem lastUpdated nem versão mudam
        def antes = Persistence.withNewSession { E.get(id) }
        E.chamadas.clear()
        Thread.sleep(5)
        E.withTransaction { E.get(id).save(failOnError: true, flush: true) }
        def depois = Persistence.withNewSession { E.get(id) }
        assert !E.chamadas.contains('beforeUpdate') && !E.chamadas.contains('afterUpdate')
        assert depois.lastUpdated == antes.lastUpdated && depois.version == antes.version

        E.chamadas.clear()
        E.withTransaction { E.get(id).delete() }
        assert E.chamadas.contains('afterDelete')
    }

    @Test
    void 'where vira HQL e a mesma forma de consulta reaproveita o plano do Hibernate'() {
        def ana = new Autor(nome: 'Ana', idade: 30).save(failOnError: true, flush: true)
        new Livro(titulo: 'Groovy', autor: ana, preco: 50.0G).save(failOnError: true, flush: true)
        new Livro(titulo: 'Gradle', autor: ana, preco: 20.0G).save(failOnError: true, flush: true)
        def stats = datastore.sessionFactory.statistics
        stats.clear()
        Closure<List<String>> consulta = { String nome, BigDecimal minimo ->
            Livro.where { autor.nome == nome && preco > minimo }.list(sort: 'titulo')*.titulo
        }
        assert consulta('Ana', 10.0G) == ['Gradle', 'Groovy']
        long hits = stats.queryPlanCacheHitCount
        assert consulta('Ana', 30.0G) == ['Groovy'] && consulta('Bia', 0.0G) == []
        // antes (JPA Criteria): a tradução era refeita a cada consulta
        assert stats.queryPlanCacheHitCount >= hits + 2
        assert stats.queries.any { it.contains('join e.autor j1') && it.contains('j1.nome = :p1') && it.contains('order by e.titulo asc') }
        assert Livro.where { autor.nome == 'Ana' }.count() == 2
        assert Livro.where { titulo in [] }.list() == [] && Livro.where { !(titulo in ['Gradle']) }.list()*.titulo == ['Groovy']
    }

    @Test
    void 'finders, list(params) e findAllWhere tambem em HQL com o plano reaproveitado'() {
        def ana = new Autor(nome: 'Ana', idade: 30).save(failOnError: true, flush: true)
        new Autor(nome: 'Bia', idade: 40).save(failOnError: true, flush: true)
        new Livro(titulo: 'Groovy', autor: ana, preco: 50.0G).save(failOnError: true, flush: true)
        def stats = datastore.sessionFactory.statistics
        Closure rodar = {
            [Autor.findAllByIdadeGreaterThan(20, [sort: 'nome', order: 'desc'])*.nome, Autor.findByNome('Ana')?.nome,
             Autor.countByNomeIlikeOrIdade('b%', '30'), Autor.list(max: 1, offset: 1, sort: 'nome')*.nome,
             Autor.findAllWhere(nome: 'Bia')*.idade, Livro.findAllByAutor(ana)*.titulo, Autor.findAllByNomeNotInList([])*.nome.sort()]
        }
        def esperado = [['Bia', 'Ana'], 'Ana', 2L, ['Bia'], [40], ['Groovy'], ['Ana', 'Bia']]
        assert rodar() == esperado
        stats.clear()
        assert rodar() == esperado
        // antes (JPA Criteria): nenhuma destas consultas reaproveitava o plano
        assert stats.queryPlanCacheHitCount >= 7
        assert stats.queries.any { it.contains('lower(e.nome) like :p1 or e.idade = :p2') }
    }

    @Test
    void 'getAll numa consulta so, na ordem dos ids, e exists sem carregar a entidade'() {
        def ids = ['Aa', 'Bb', 'Cc'].collect { new Autor(nome: it).save(failOnError: true, flush: true).id }
        def stats = datastore.sessionFactory.statistics
        stats.clear()
        def lista = Autor.getAll([ids[2], -1L, ids[0], ids[2].toString(), null])
        assert lista*.nome == ['Cc', null, 'Aa', 'Cc', null]
        assert stats.prepareStatementCount == 1   // antes: uma consulta por id
        stats.clear()
        assert Autor.exists(ids[1]) && !Autor.exists(-1L) && !Autor.exists('abc') && !Autor.exists(null)
        assert stats.entityLoadCount == 0         // antes: carregava a entidade inteira
        assert Autor.getAll([]) == []
    }

    @Test
    void 'sort por associacao usa left join e sort invalido de params e ignorado'() {
        Livro.withTransaction {
            def a = new org.grox.testdomain.Carro(modelo: 'ordem-a')
            a.motor = new org.grox.testdomain.Motor(serie: 'ordem-z', carro: a)
            a.save(failOnError: true)
            new org.grox.testdomain.Carro(modelo: 'ordem-b').save(failOnError: true, flush: true)
        }
        try {
            def q = org.grox.testdomain.Carro.where { modelo in ['ordem-a', 'ordem-b'] }
            // antes: inner join, e o carro sem motor sumia
            assert q.list(sort: 'motor.serie')*.modelo as Set == ['ordem-a', 'ordem-b'] as Set
            def pagina = q.list(max: 10, sort: 'motor.serie', order: 'desc')
            assert pagina.size() == 2 && pagina.totalCount == 2   // antes: 1 linha e totalCount 2
            assert q.list(sort: 'motor.naoExiste')*.modelo.size() == 2   // vindo de params: ignorado (antes, 500)
            // o filtro pela associação continua sendo inner join
            assert org.grox.testdomain.Carro.where { motor.serie == 'ordem-z' }.list(sort: 'motor.serie')*.modelo == ['ordem-a']
        } finally {
            org.grox.testdomain.Carro.executeUpdate("delete from Carro where modelo like 'ordem-%'")
            org.grox.testdomain.Motor.executeUpdate("delete from Motor where serie = 'ordem-z'")
        }
    }

    @Test
    void 'hibernate-filter: filtro padrao, withoutHibernateFilters, enable e disable'() {
        def P = org.grox.testdomain.Produto
        Livro.withTransaction {
            new org.grox.testdomain.Produto(nome: 'caro A').save(failOnError: true)
            new org.grox.testdomain.Produto(nome: 'barato B').save(failOnError: true)
            new org.grox.testdomain.Produto(nome: 'caro C', ativo: false).save(failOnError: true, flush: true)
        }
        Livro.withTransaction {
            assert P.list()*.nome.sort() == ['barato B', 'caro A']                       // ativoFilter (default: true)
            assert P.withoutHibernateFilters { P.list()*.nome.sort() } == ['barato B', 'caro A', 'caro C']
            assert P.list().size() == 2                                                   // religado depois do bloco
            P.enableHibernateFilter('caroFilter')
            assert P.list()*.nome == ['caro A']
            P.disableHibernateFilter('caroFilter')
            assert P.withoutHibernateFilter('ativoFilter') { P.count() } == 3
        }
    }

    @Test
    void 'first com argumentos, opcoes no mapa do executeQuery e offset negativo'() {
        autor('Ana', 30)
        autor('Bruno', 17)
        assert Autor.first([sort: 'nome', readOnly: true]).nome == 'Ana' && Autor.last(sort: 'nome').nome == 'Bruno'
        assert Autor.executeQuery('select a.nome from Autor a order by a.nome', [max: 1]) == ['Ana']
        assert Autor.executeQuery('select a.nome from Autor a where a.idade > :i order by a.nome', [i: 10, max: 1, offset: 1]) == ['Bruno']
        assert Autor.list(max: 10, offset: -10, sort: 'nome')*.nome == ['Ana', 'Bruno']
        // lock, readOnly, timeout, fetchSize e flushMode aplicados (antes só max/offset)
        Autor.withTransaction {
            def a = Autor.findAll('from Autor a where a.nome = :n', [n: 'Ana', lock: true, timeout: 5, fetchSize: 10])[0]
            assert a.nome == 'Ana' && Autor.withSession { it.getCurrentLockMode(a) } == org.hibernate.LockMode.PESSIMISTIC_WRITE
            def ro = Autor.findAll('from Autor a where a.nome = :n', [n: 'Bruno', readOnly: true, flushMode: 'manual'])[0]
            assert Autor.withSession { it.isReadOnly(ro) }
        }
        assert Autor.createCriteria().list(max: 10, offset: -10) { order 'nome' }*.nome == ['Ana', 'Bruno']
    }

    @Test
    void 'finders booleanos do GORM'() {
        autor('Ana', 30)
        autor('Bruno', 17).with { ativo = false; save(flush: true) }
        autor('Carla', 45)
        assert Autor.findAllAtivo()*.nome.sort() == ['Ana', 'Carla']
        assert Autor.findAllAtivo(true)*.nome.sort() == ['Ana', 'Carla']   // argumento extra ignorado, como no GORM
        assert Autor.findAllNotAtivo()*.nome == ['Bruno']
        assert Autor.findAllAtivo([sort: 'nome', order: 'desc'])*.nome == ['Carla', 'Ana']
        assert Autor.findAtivoByNome('Carla').idade == 45
        assert Autor.findAtivoByNome('Bruno') == null
        // Or: a condição booleana continua obrigatória (ativo AND (nome OR idade))
        assert Autor.findAllAtivoByNomeOrIdade('Bruno', 45)*.nome == ['Carla']
        assertThrows(MissingMethodException) { Autor.findAllNome() }   // não booleana
    }

    @Test
    void 'associacoes: addTo, cascade, lazy loading, removeFrom e delete em cascata'() {
        def a = new Autor(nome: 'Ana')
        a.addToLivros(titulo: 'Primeiro', preco: 10.5G).addToLivros(new Livro(titulo: 'Segundo'))
        assert a.livros.every { it.autor.is(a) }
        a.save(failOnError: true)
        assert Livro.count() == 2 && a.livros.every { it.id }

        Persistence.withNewSession {
            def carregado = Autor.get(a.id)
            assert carregado.livros*.titulo.sort() == ['Primeiro', 'Segundo']
            def livro = Livro.findByTitulo('Segundo')
            assert livro.autor.nome == 'Ana'
            assert Livro.findAllByAutor(carregado).size() == 2
            assert Livro.findAllBySituacao(Situacao.ATIVO).size() == 2
            assert Livro.findAllBySituacao('ATIVO').size() == 2
        }

        Autor.withTransaction {
            def carregado = Autor.get(a.id)
            carregado.removeFromLivros(carregado.livros.find { it.titulo == 'Primeiro' })
            carregado.save()
        }
        assert Livro.list()*.titulo == ['Segundo']

        // removeFrom + save + delete, sem transação em volta: o save() já apagou o filho, e o delete() não falha
        Persistence.withNewSession {
            def carregado = Autor.get(a.id)
            carregado.addToLivros(new Livro(titulo: 'Terceiro')).save(failOnError: true, flush: true)
            def terceiro = Livro.findByTitulo('Terceiro')
            carregado.removeFromLivros(terceiro)
            carregado.save()
            terceiro.delete()
        }
        assert Livro.list()*.titulo == ['Segundo']

        Autor.withTransaction { Autor.get(a.id).delete() }
        assert Autor.count() == 0 && Livro.count() == 0
    }

    @Test
    void 'transacoes: commit, rollback por excecao e por status, participacao'() {
        Autor.withTransaction { autor('Ana') }
        assertThrows(IllegalStateException) {
            Autor.withTransaction {
                autor('Bruno')
                throw new IllegalStateException('falha')
            }
        }
        Autor.withTransaction { status ->
            autor('Carla')
            status.setRollbackOnly()
        }
        Autor.withTransaction {
            autor('Dani')
            Autor.withTransaction { st -> assert !st.newTransaction; autor('Edu') }
        }
        assert Autor.list()*.nome == ['Ana', 'Dani', 'Edu']
    }

    @Test
    void 'HQL: executeQuery, findAll, find e executeUpdate'() {
        autor('Ana', 30)
        autor('Bruno', 17)
        assert Autor.executeQuery('select a.nome from Autor a where a.idade > :i', [i: 18]) == ['Ana']
        assert Autor.executeQuery('select count(a) from Autor a')[0] == 2
        assert Autor.findAll('from Autor a where a.idade < ?1', [18])*.nome == ['Bruno']
        assert Autor.find('from Autor a order by a.idade desc').nome == 'Ana'
        assert Autor.executeUpdate('update Autor a set a.idade = a.idade + 1') == 2
        assert Autor.findByNome('Bruno').idade == 18
    }

    @Test
    void 'JSON de entidades com associacoes rasas'() {
        def a = new Autor(nome: 'Ana', idade: 30)
        a.addToLivros(titulo: 'Um')
        a.save(failOnError: true)
        Persistence.withNewSession {
            def json = new groovy.json.JsonSlurper().parseText(JsonSupport.toJson(Autor.get(a.id)))
            assert json.id == a.id && json.nome == 'Ana' && json.idade == 30
            assert json.livros == [[id: a.livros[0].id]]
            assert !json.containsKey('version') && !json.containsKey('errors')
            def livroJson = new groovy.json.JsonSlurper().parseText(JsonSupport.toJson(Livro.findByTitulo('Um')))
            assert livroJson.autor == [id: a.id] && livroJson.situacao == 'ATIVO'
        }
    }

    @Test
    void 'construtor da domain chama os init dos traits direto, sem call site dinamico'() {
        def calls = []
        int indy = 0
        def bytes = Autor.getResourceAsStream('Autor.class').bytes
        new groovyjarjarasm.asm.ClassReader(bytes).accept(new groovyjarjarasm.asm.ClassVisitor(groovyjarjarasm.asm.Opcodes.ASM9) {
            @Override
            groovyjarjarasm.asm.MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                if (name != '<init>' || desc != '()V') return null
                new groovyjarjarasm.asm.MethodVisitor(groovyjarjarasm.asm.Opcodes.ASM9) {
                    @Override
                    void visitMethodInsn(int op, String owner, String n, String d, boolean itf) {
                        if (n == '$init$') calls << owner.tokenize('/').last()
                    }

                    @Override
                    void visitInvokeDynamicInsn(String n, String d, groovyjarjarasm.asm.Handle h, Object... args) { indy++ }
                }
            }
        }, 0)
        // antes: invokedynamic, que religava quando o Hibernate instanciava o proxy (subclasse) pelo mesmo construtor
        assert calls.contains('GormEntity$Trait$Helper') && calls.contains('ValidationSupport$Trait$Helper') && indy == 0
        assert new Autor(nome: 'Ana').nome == 'Ana' && new Autor().errors != null
    }

    @Test
    void 'embedded grava o componente nas colunas do dono, com consulta, validacao, JSON e binding'() {
        def Pessoa = org.grox.testdomain.Pessoa
        // o Endereco está em grails-app/domain (recebeu id/version da AST), mas é componente: sem tabela nem API estática
        assert !datastore.domains.containsKey(org.grox.testdomain.Endereco) && !Gorm.isDomain(org.grox.testdomain.Endereco)
        def end = datastore.domains[Pessoa].persistentProperties.endereco
        assert end.kind == org.grox.data.DomainProperty.Kind.EMBEDDED && end.embeddedProperties.keySet() == ['rua', 'cidade', 'uf', 'numeroPredial'] as Set
        Long id = Pessoa.withTransaction {
            new org.grox.testdomain.Pessoa(nome: 'Ana', endereco: [rua: 'Rua A', cidade: 'Curitiba', uf: 'PR', numeroPredial: '10'],
                    contato: [email: 'ana@x.com']).save(failOnError: true, flush: true).id
        }
        Pessoa.withTransaction { new org.grox.testdomain.Pessoa(nome: 'Bia', endereco: new org.grox.testdomain.Endereco(cidade: 'Rio', uf: org.grox.testdomain.Uf.RJ)).save(failOnError: true) }
        // colunas do GORM: <propriedade>_<campo>, na tabela do dono
        def linha = Pessoa.withSession { s -> s.createNativeQuery("select endereco_rua, endereco_cidade, endereco_uf, endereco_numero_predial, contato_email, contato_telefone from pessoa where nome = 'Ana'", Object[]).singleResult }
        assert linha as List == ['Rua A', 'Curitiba', 'PR', 10, 'ana@x.com', null]
        // consultas pelo caminho do componente (where, criteria com conversão de String para enum, findAllWhere e sort)
        assert Pessoa.where { endereco.cidade == 'Curitiba' }.list()*.nome == ['Ana']
        assert Pessoa.createCriteria().list { eq('endereco.uf', 'RJ') }*.nome == ['Bia']
        assert Pessoa.findAllWhere('endereco.cidade': 'Rio')*.nome == ['Bia']
        assert Pessoa.createCriteria().list { order('endereco.cidade', 'desc') }*.nome == ['Bia', 'Ana']
        // carga, componente nulo, alteração por dirty checking
        Pessoa.withTransaction {
            def ana = Pessoa.get(id)
            assert ana.endereco.cidade == 'Curitiba' && ana.endereco.numeroPredial == 10 && ana.contato.email == 'ana@x.com'
            ana.endereco.cidade = 'Londrina'
        }
        assert Pessoa.withTransaction { Pessoa.findByNome('Bia').contato } == null
        assert Pessoa.withTransaction { Pessoa.get(id).endereco.cidade } == 'Londrina'
        // JSON: o componente vira um objeto aninhado
        Map json = Pessoa.withTransaction { org.grox.data.DomainJson.entity(Pessoa.get(id)) }
        assert json.endereco == [rua: 'Rua A', cidade: 'Londrina', uf: org.grox.testdomain.Uf.PR, numeroPredial: 10] && json.contato == [email: 'ana@x.com', telefone: null]
        // obrigatório por padrão, como no GORM (o contato é nullable)
        def sem = new org.grox.testdomain.Pessoa(nome: 'Caio')
        assert !sem.validate() && sem.errors.getFieldError('endereco')?.code == 'default.null.message' && !sem.errors.getFieldError('contato')
        // as constraints do componente valem no validate() do dono, no campo endereco.rua
        def longa = new org.grox.testdomain.Pessoa(nome: 'Davi', endereco: [rua: 'x' * 61, cidade: 'Rio'])
        assert !longa.validate() && longa.errors.getFieldError('endereco.rua')?.codes?.contains('pessoa.endereco.rua.maxSize.exceeded')
        assert longa.validate(['nome']) && longa.validate(['endereco']) == false
        assert new org.grox.testdomain.Pessoa(nome: 'Eva', endereco: [rua: 'x' * 60]).validate()
        Pessoa.executeUpdate('delete from Pessoa')
    }

    @Test
    void 'properties de uma instancia devolve o mapa das propriedades'() {
        def autor = new Autor(nome: 'Ana').save(failOnError: true, flush: true)
        // antes: StackOverflowError (o setProperties do binding fazia o getProperties do Groovy listar a si mesmo)
        Map props = autor.properties
        assert props.nome == 'Ana' && props.id == autor.id
        assert !props.containsKey('properties') && !props.keySet().any { it.startsWith('org_grox_') }
        props.nome = 'Bia'
        assert autor.nome == 'Ana'
        assert autor.properties.subMap(['nome']) == [nome: 'Ana']
        // cópia, como no Grails: sem o id
        def copia = new Autor(autor.properties)
        assert copia.nome == 'Ana' && copia.id == null
        def outro = new Autor(nome: 'x')
        outro.properties = autor
        assert outro.nome == 'Ana' && outro.id == null
        // na classe: não estoura
        assert Autor.properties != null
    }
}
