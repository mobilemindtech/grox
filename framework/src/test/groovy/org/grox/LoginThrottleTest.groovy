package org.grox

import org.grox.security.LoginThrottle
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test

/** Bloqueio de login: contagem, prazo a partir do bloqueio, liberação, Redis e falha do armazenamento. */
class LoginThrottleTest {

    /** Os mesmos cenários em memória e no Redis. */
    static void cenarios(LoginThrottle t) {
        // 3 senhas erradas do usuário (de IPs diferentes) bloqueiam o usuário em qualquer IP
        t.failed('1.1.1.1', 'Ana')
        t.failed('2.2.2.2', 'ana')
        assert t.retryAfter('3.3.3.3', 'ana') == 0
        t.failed('3.3.3.3', 'ANA')
        assert (t.retryAfter('9.9.9.9', 'ana') as int) in 1..60
        assert t.retryAfter('9.9.9.9', 'bia') == 0

        // 2 do mesmo IP bloqueiam só o par (IP, usuário)
        t.failed('5.5.5.5', 'caio')
        t.failed('5.5.5.5', 'caio')
        assert t.retryAfter('5.5.5.5', 'caio') > 0
        assert t.retryAfter('6.6.6.6', 'caio') == 0

        // a lista e a liberação manual (de todos os IPs)
        def bloqueados = t.locked()
        assert bloqueados.find { it.username == 'ana' && it.ip == null }.secondsLeft > 0
        assert bloqueados.find { it.username == 'caio' && it.ip == '5.5.5.5' }
        assert t.unlock('CAIO')
        assert t.retryAfter('5.5.5.5', 'caio') == 0
        assert !t.unlock('caio')   // sem bloqueio: nada a liberar
        assert t.locked()*.username == ['ana']

        // login certo zera as falhas do usuário: depois dele, 2 novas falhas não bloqueiam
        t.failed('7.7.7.7', 'davi')
        t.failed('8.8.8.8', 'davi')
        t.succeeded('1.1.1.1', 'davi')
        t.failed('7.7.7.7', 'davi')
        assert t.retryAfter('8.8.8.8', 'davi') == 0
    }

    @Test
    void 'em memoria'() {
        def t = new LoginThrottle(2, 3, 60, 60)
        assert t.maxAttempts == 2 && t.lockMinutes == 1
        cenarios(t)
    }

    @Test
    void 'bloqueio conta a partir da falha que atinge o limite'() {
        def t = new LoginThrottle(0, 2, 1, 120)   // janela de 1 s, bloqueio de 2 min
        t.failed('1.1.1.1', 'eva')
        t.failed('1.1.1.1', 'eva')
        Thread.sleep(1100)   // passou a janela, o bloqueio continua
        assert t.retryAfter('1.1.1.1', 'eva') > 100
        assert t.maxAttempts == 2 && t.lockMinutes == 2
    }

    @Test
    void 'no Redis, compartilhado entre nos'() {
        Assumptions.assumeTrue(RedisSessionTest.redisInstalled(), 'redis-server não instalado')
        int port = RedisSessionTest.freePort()
        def redis = RedisSessionTest.startRedis(port)
        try {
            def url = "redis://localhost:${port}".toString()
            def no1 = new LoginThrottle(2, 3, 60, 60, new LoginThrottle.RedisStore(url, 'app:login:'))
            def no2 = new LoginThrottle(2, 3, 60, 60, new LoginThrottle.RedisStore(url, 'app:login:'))
            def outraApp = new LoginThrottle(2, 3, 60, 60, new LoginThrottle.RedisStore(url, 'outra:login:'))
            try {
                no1.failed('1.1.1.1', 'gil')
                no2.failed('1.1.1.1', 'gil')
                assert no1.retryAfter('1.1.1.1', 'gil') > 0 && no2.retryAfter('1.1.1.1', 'gil') > 0
                assert outraApp.retryAfter('1.1.1.1', 'gil') == 0   // o prefixo separa as apps
                assert no2.unlock('gil') && no1.retryAfter('1.1.1.1', 'gil') == 0
                cenarios(no1)
            } finally {
                [no1, no2, outraApp]*.close()
            }
        } finally {
            redis.destroy()
        }
    }

    @Test
    void 'Redis fora do ar nao impede o login'() {
        def t = new LoginThrottle(1, 1, 60, 60, new LoginThrottle.RedisStore("redis://localhost:${RedisSessionTest.freePort()}".toString(), 'x:'))
        try {
            t.failed('1.1.1.1', 'hugo')
            assert t.retryAfter('1.1.1.1', 'hugo') == 0
            t.succeeded('1.1.1.1', 'hugo')
        } finally {
            t.close()
        }
    }
}
