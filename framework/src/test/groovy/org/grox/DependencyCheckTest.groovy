package org.grox

import org.grox.core.Autowirer
import org.grox.core.Config
import org.grox.core.DependencyCheck
import org.grox.core.DependencyCheck.Mode
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired

import java.util.concurrent.ExecutorService

import static org.junit.jupiter.api.Assertions.assertThrows

/** {@code grox.di.check}: dependências sem bean apontadas no fim da subida. */
class DependencyCheckTest {

    static class LivroService {}
    static class OutroService {}

    static class Base {
        def comumService
    }

    static class LivroController extends Base {
        def livroService                    // injetada
        def livroServce                     // nome sem o sufixo: não parece dependência
        def emprestimoService               // sem bean
        OutroService trocadoService         // bean de outro tipo
        ExecutorService executorService     // preenchida pela própria classe
        static def estaticaService
        @Autowired
        def relogio                         // anotada, sem bean
        @Autowired(required = false)
        def opcional
        String service

        def getPreguicosoService() { throw new IllegalStateException('getter da app não é chamado') }
        void setPreguicosoService(Object v) {}
    }

    static class AutorController extends Base {}

    private static Autowirer autowirer(Mode mode) {
        def a = new Autowirer([livroService: new LivroService(), trocadoService: new LivroService()])
        a.check = new DependencyCheck(mode)
        a
    }

    @Test
    void 'fail lista de uma vez o que ficou null, uma vez por propriedade'() {
        def a = autowirer(Mode.FAIL)
        def c = new LivroController()
        a.autowire(c)
        a.autowire(new LivroController())
        a.autowire(new AutorController())
        c.executorService = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor() // depois da injeção, como um @PostConstruct
        def e = assertThrows(IllegalStateException) { a.check.finish() }
        c.executorService.close()
        String p = DependencyCheckTest.name
        assert e.message.readLines().drop(1)*.trim() == [
                "- ${p}\$Base.comumService: não há bean 'comumService'",
                "- ${p}\$LivroController.emprestimoService: não há bean 'emprestimoService'",
                "- ${p}\$LivroController.relogio: não há bean 'relogio'",
                "- ${p}\$LivroController.trocadoService: o bean 'trocadoService' é ${p}\$LivroService, e a propriedade é ${p}\$OutroService"]*.toString()
    }

    @Test
    void 'warn e classes injetadas depois da subida nao falham'() {
        def a = autowirer(Mode.WARN)
        a.autowire(new LivroController())
        a.check.finish()
        assert a.autowire(new AutorController()) instanceof AutorController
    }

    @Test
    void 'so verifica as classes dos pacotes da aplicacao'() {
        def finish = { List<String> pacotes ->
            def a = new Autowirer([:])
            a.check = new DependencyCheck(Mode.FAIL, pacotes)
            a.autowire(new AutorController())
            a.check.finish()
        }
        finish(['org.outro', 'org.gro'])
        assertThrows(IllegalStateException) { finish(['org.outro', 'org.grox']) }
    }

    @Test
    void 'modo pela configuracao'() {
        assert DependencyCheck.modeOf(new Config([:]), true) == Mode.WARN
        assert DependencyCheck.modeOf(new Config([:]), false) == Mode.OFF
        assert DependencyCheck.modeOf(new Config([grox: [di: [check: 'fail']]]), false) == Mode.FAIL
        assert DependencyCheck.modeOf(new Config([grox: [di: [check: false]]]), true) == Mode.OFF // off do YAML
        assertThrows(IllegalArgumentException) { DependencyCheck.modeOf(new Config([grox: [di: [check: 'sim']]]), true) }
    }
}
