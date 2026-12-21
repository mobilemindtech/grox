package org.grox

import org.grox.core.Config
import org.grox.session.SessionConfig
import org.junit.jupiter.api.Test

/** Sessão pelas chaves do Grox ou, na falta delas, pelas do Spring Session/Spring Boot de uma app Grails. */
class SessionConfigTest {

    @Test
    void 'padrao: memoria, GROXSESSIONID, 30 minutos'() {
        def c = new Config([:])
        assert SessionConfig.store(c) == 'memory'
        assert SessionConfig.cookieName(c) == 'GROXSESSIONID'
        assert SessionConfig.timeout(c) == 1800
        assert SessionConfig.redisUrl(c) == 'redis://localhost:6379'
    }

    @Test
    void 'app Grails com Spring Session no Redis'() {
        def c = new Config([spring: [session: [redis: ['flush-mode': 'on_save', namespace: 'spring:session:app']],
                                     data: [redis: [host: 'redis.interno', port: 6380, password: '', timeout: 2000]]],
                            server: [servlet: [session: [timeout: '60m', cookie: [name: 'APPSESSION']]]]])
        assert SessionConfig.store(c) == 'redis'
        assert SessionConfig.redisUrl(c) == 'redis://redis.interno:6380'
        assert SessionConfig.redisSource(c) == 'spring.data.redis'
        assert SessionConfig.cookieName(c) == 'APPSESSION'
        assert SessionConfig.timeout(c) == 3600
    }

    @Test
    void 'senha, usuario, banco, ssl e o legado spring redis'() {
        def c = new Config([spring: [redis: [host: 'r', password: 'p@ss w', database: 2, ssl: [enabled: true]]]])
        assert SessionConfig.redisUrl(c) == 'rediss://:p%40ss%20w@r:6379/2'
        assert SessionConfig.masked(SessionConfig.redisUrl(c)) == 'rediss://***@r:6379/2'
        assert SessionConfig.buildUrl('h', '1', 'u', 's', null, false) == 'redis://u:s@h:1'
        assert SessionConfig.redisUrl(new Config([spring: [data: [redis: [url: 'redis://x:1']]]])) == 'redis://x:1'
    }

    @Test
    void 'as chaves do Grox tem precedencia'() {
        def c = new Config([grox: [session: [store: 'memory', timeout: 99, cookieName: 'G', redis: [url: 'redis://g:1']]],
                            spring: [session: ['store-type': 'redis', timeout: '2h'], data: [redis: [host: 's']]],
                            server: [servlet: [session: [cookie: [name: 'S']]]]])
        assert SessionConfig.store(c) == 'memory'
        assert SessionConfig.timeout(c) == 99
        assert SessionConfig.cookieName(c) == 'G'
        assert SessionConfig.redisUrl(c) == 'redis://g:1'
        assert SessionConfig.store(new Config([spring: [session: ['store-type': 'none', redis: [namespace: 'x']]]])) == 'memory'
        assert SessionConfig.timeout(new Config([spring: [session: [timeout: '2h']]])) == 7200
    }

    @Test
    void 'duracoes do Spring'() {
        assert SessionConfig.seconds('3600') == 3600
        assert SessionConfig.seconds('30s') == 30
        assert SessionConfig.seconds('1d') == 86400
        assert SessionConfig.seconds('PT1H30M') == 5400
        assert SessionConfig.seconds('1500ms') == 1
    }
}
