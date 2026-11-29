package org.grox

import groovy.concurrent.Actor
import org.grox.service.ServiceAdvice
import org.grox.service.ServiceInterceptor
import org.grox.service.ServiceInvocation
import org.grox.service.ServiceProxies
import org.junit.jupiter.api.Test

import static org.junit.jupiter.api.Assertions.assertThrows

/** Proxy gerado dos services ({@code ServiceProxyClass}): chamada direta ao alvo e cadeia de {@link ServiceAdvice}. */
class ServiceProxyTest {

    static class Calculo {
        String dependencia
        List<String> log = []

        int soma(int a, int b) { a + b }
        long dobro(long v) { v * 2 }
        double metade(double v) { v / 2 }
        boolean par(int v) { v % 2 == 0 }
        void registrar(String s) { log << s }
        String nome() { dependencia }
        String fmt(String s) { "s:$s" }
        String fmt(int i) { "i:$i" }
        String varios(String... partes) { partes.join('-') }
        Object falha() { throw new IOException('checada') }
        Integer nulo() { null }
    }

    /** Cadeia que registra a ordem e o nome do método. */
    static Map<String, List<ServiceAdvice>> marcando(List<String> ordem, String... metodos) {
        Map<String, List<ServiceAdvice>> m = [:]
        for (String nome : metodos) {
            ServiceAdvice fora = (ServiceInvocation c) -> { ordem << "fora:${c.methodName}".toString(); c.proceed() }
            ServiceAdvice dentro = (ServiceInvocation c) -> { ordem << "dentro:${c.arguments.length}".toString(); c.proceed() }
            m[nome] = [fora, dentro]
        }
        m
    }

    @Test
    void 'subclasse gerada chama o alvo direto e passa pelos advices'() {
        def target = new Calculo(dependencia: 'injetada')
        List<String> ordem = []
        def proxy = (Calculo) ServiceProxies.create(Calculo, target, false,
                marcando(ordem, 'soma', 'dobro', 'metade', 'par', 'registrar', 'fmt', 'varios', 'falha', 'nulo'), [])
        assert proxy.getClass().name.contains('$GroxProxy')
        assert !proxy.is(target)
        // sem advice: direto ao alvo, que tem as dependências
        assert proxy.nome() == 'injetada' && ordem.isEmpty()
        assert proxy.soma(2, 3) == 5
        assert ordem == ['fora:soma', 'dentro:2']
        assert proxy.dobro(21L) == 42L && proxy.metade(3d) == 1.5d && proxy.par(4) && !proxy.par(3)
        proxy.registrar('x')
        assert target.log == ['x']
        assert proxy.fmt('a') == 's:a' && proxy.fmt(7) == 'i:7'
        assert proxy.varios('a', 'b') == 'a-b'
        assert proxy.nulo() == null
        assertThrows(IOException) { proxy.falha() }
        // pelo despacho dinâmico do Groovy também
        def dinamico = proxy
        assert dinamico.soma(1, 1) == 2 && dinamico.fmt(1) == 'i:1'
    }

    @Test
    void 'ator: chamadas viram mensagens e o resultado volta'() {
        List<Actor> actors = []
        def proxy = (Calculo) ServiceProxies.create(Calculo, new Calculo(dependencia: 'd'), true, [:], actors)
        try {
            assert actors.size() == 1
            assert proxy.soma(20, 22) == 42 && proxy.nome() == 'd'
            assertThrows(IOException) { proxy.falha() }
        } finally {
            actors*.stop()
        }
    }

    @Test
    void 'interceptador no formato antigo, com closures, continua valendo'() {
        ServiceInterceptor antigo = new ServiceInterceptor() {
            int getOrder() { 1 }

            Map<String, Closure> interceptors(Class<?> type, Object target, Set<String> methods) {
                [soma: { Closure call -> (int) call.call() * 10 }]
            }
        }
        Map<String, ServiceAdvice> advices = antigo.advices(Calculo, null, ['soma'] as Set)
        def proxy = (Calculo) ServiceProxies.create(Calculo, new Calculo(), false, [soma: [advices.soma]], [])
        assert proxy.soma(1, 2) == 30
    }
}
