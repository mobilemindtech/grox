package org.grox

import groovyjarjarasm.asm.ClassReader
import groovyjarjarasm.asm.ClassVisitor
import groovyjarjarasm.asm.Handle
import groovyjarjarasm.asm.MethodVisitor
import groovyjarjarasm.asm.Opcodes
import org.codehaus.groovy.control.CompilationUnit
import org.codehaus.groovy.control.CompilerConfiguration
import org.codehaus.groovy.control.MultipleCompilationErrorsException
import org.codehaus.groovy.control.Phases
import org.grox.core.Config
import org.grox.data.Datastore
import org.grox.data.Gorm
import org.grox.testdomain.Autor
import org.grox.testdomain.Livro
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

import static org.junit.jupiter.api.Assertions.assertThrows

/** {@code @GrailsCompileStatic} e {@code @GrailsTypeChecked}: o que compila, o que é recusado e o que roda. */
class GrailsCompileStaticTest {

    static Datastore datastore

    @BeforeAll
    static void start() {
        datastore = new Datastore(new Config([dataSource: [url: 'jdbc:h2:mem:estatico;DB_CLOSE_DELAY=-1', dbCreate: 'create-drop']]),
                [Autor, Livro], GrailsCompileStaticTest.classLoader)
        Gorm.init(datastore)
    }

    @AfterAll
    static void stop() {
        Gorm.reset()
    }

    /** Compila como no layout do Grails: chave = caminho em grails-app/. */
    private static Map<String, byte[]> compila(Map<String, String> fontes) {
        def config = new CompilerConfiguration()
        config.targetDirectory = File.createTempDir()
        def unit = new CompilationUnit(config, null, new GroovyClassLoader(GrailsCompileStaticTest.classLoader, config))
        fontes.each { nome, texto -> unit.addSource("/app/grails-app/${nome}".toString(), "import grails.compiler.*\nimport org.grox.testdomain.*\n$texto".toString()) }
        try {
            unit.compile(Phases.CLASS_GENERATION)
            unit.classes.collectEntries { [it.name, it.bytes] }
        } finally {
            config.targetDirectory.deleteDir()
        }
    }

    private static String erro(Map<String, String> fontes) {
        assertThrows(MultipleCompilationErrorsException) { compila(fontes) }.message
    }

    private static Class<?> classe(Map<String, String> fontes, String nome) {
        def bytes = compila(fontes)
        def loader = new ClassLoader(GrailsCompileStaticTest.classLoader) {
            @Override
            protected Class<?> findClass(String n) {
                byte[] b = bytes[n]
                if (b == null) throw new ClassNotFoundException(n)
                defineClass(n, b, 0, b.length)
            }
        }
        loader.loadClass(nome)
    }

    static final String CONSULTAS = '''
        @GrailsCompileStatic
        class ConsultaService {
            Autor cria(String nome, List<String> titulos) {
                Autor a = new Autor(nome: nome)
                for (String t : titulos) a.addToLivros(new Livro(titulo: t))
                a.save(flush: true, failOnError: true)
            }
            String finder(String nome) { Autor.findByNome(nome).nome.toUpperCase() }
            List<Livro> todos(String t) { Livro.findAllByTituloLike(t) }
            long conta(String nome) { Autor.countByNome(nome) }
            List criteria(String nome, String t) {
                Livro.withCriteria {
                    autor { eq 'nome', nome }
                    or {
                        like 'titulo', prefixo(t)
                        isNull 'titulo'
                    }
                    order 'titulo', 'desc'
                }
            }
            Object contaCriteria() {
                def c = Livro.createCriteria()
                c.get { projections { count() } }
            }
            List<Livro> onde(String t) { Livro.where { titulo == t }.list() }
            Object idDoAutor(Livro l) { l.autorId }
            private String prefixo(String t) { t + '%' }
        }'''

    @Test
    void 'consultas do GORM compiladas estaticamente rodam como as dinamicas'() {
        def service = classe('services/ConsultaService.groovy': CONSULTAS, 'ConsultaService').getDeclaredConstructor().newInstance()
        Autor.withTransaction { status ->
            service.cria('Machado', ['Dom Casmurro', 'Quincas Borba', 'Dom Pedro'])
            assert service.finder('Machado') == 'MACHADO'
            assert service.todos('Dom%')*.titulo.sort() == ['Dom Casmurro', 'Dom Pedro']
            assert service.conta('Machado') == 1L
            assert service.criteria('Machado', 'Dom')*.titulo == ['Dom Pedro', 'Dom Casmurro']
            assert service.contaCriteria() == 3L
            assert service.onde('Quincas Borba').size() == 1
            Livro livro = Livro.findByTitulo('Dom Pedro')
            assert service.idDoAutor(livro) == livro.autor.id
            status.setRollbackOnly()
        }
    }

    @Test
    void 'o bytecode e estatico, e o GrailsTypeChecked e o SKIP mantem o dinamico'() {
        String fonte = '''class ContaService { int soma(List<Integer> l) { l.size() + l.get(0) } }'''
        def indy = { String anotacao ->
            boolean achou = false
            new ClassReader(compila('services/ContaService.groovy': "$anotacao\n$fonte".toString())['ContaService']).accept(new ClassVisitor(Opcodes.ASM9) {
                MethodVisitor visitMethod(int acesso, String nome, String desc, String assinatura, String[] excecoes) {
                    nome != 'soma' ? null : new MethodVisitor(Opcodes.ASM9) {
                        void visitInvokeDynamicInsn(String n, String d, Handle h, Object... args) { if (n != 'cast') achou = true }   // cast: o Groovy gera também no estático
                    }
                }
            }, 0)
            achou
        }
        assert !indy('@GrailsCompileStatic')
        assert indy('') && indy('@GrailsTypeChecked')
        assert indy('@GrailsCompileStatic(groovy.transform.TypeCheckingMode.SKIP)')
    }

    @Test
    void 'domain class e controller do Grails compilam'() {
        compila('domain/Curso.groovy': '''
                @GrailsCompileStatic
                class Curso {
                    String nome
                    static hasMany = [aulas: Aula]
                    static constraints = { nome blank: false, validator: { String v, Curso c -> v != 'x' } }
                    static mapping = { table 'cursos'; aulas cascade: 'all-delete-orphan'; sort nome: 'asc' }
                    static Curso acha(String n) { findByNome(n) }
                    static List recentes() { withCriteria { projections { count() } } }
                    void inclui(Aula a) { addToAulas(a) }
                }''',
                'domain/Aula.groovy': '''
                @GrailsCompileStatic
                class Aula { String titulo; static belongsTo = [curso: Curso] }''',
                'controllers/CursoController.groovy': '''
                @GrailsCompileStatic
                class CursoController {
                    static allowedMethods = [save: 'POST']
                    def index(Integer max) { params.max = Math.min(max ?: 10, 100); respond Curso.list(params), model: [total: Curso.count()] }
                    def show(Long id) {
                        Curso c = Curso.get(id)
                        if (!c) { render status: 404; return }
                        render(contentType: 'application/json') { nome = c.nome; aulas = c.aulas*.titulo }
                    }
                    def save(Curso curso) {
                        if (!curso.validate()) { respond curso.errors, view: 'create'; return }
                        curso.save(flush: true)
                        withFormat {
                            html { flash.message = g.message(code: 'ok'); session.ultimo = curso.id; redirect action: 'index' }
                            json { respond curso, [status: 201] }
                        }
                    }
                }''')
    }

    @Test
    void 'erros de digitacao e de tipo sao recusados na compilacao'() {
        def service = { String corpo -> ['services/XService.groovy': "@GrailsCompileStatic class XService { def x(Autor a) { $corpo } }".toString()] }
        assert erro(service('a.nomee')).contains('No such property: nomee')
        assert erro(service('new Livro().tituloId')).contains('No such property: tituloId')
        assert erro(service('a.salvar()')).contains('salvar')
        assert erro(service('a.addToLivross(new Livro())')).contains('addToLivross')
        assert erro(service('Autor.procura(1)')).contains('procura')
        assert erro(service('int n = a.nome')).contains('Cannot assign value of type java.lang.String')
        assert erro(service('Integer i = Autor.findByNome("x")')).contains('Cannot assign')
        // fora de uma DSL do framework, o closure também é verificado
        assert erro(service('[1].each { naoExiste(it) }')).contains('naoExiste')
        assert erro('services/YService.groovy': '@GrailsTypeChecked class YService { def x(Autor a) { a.nomee } }').contains('nomee')
    }
}
