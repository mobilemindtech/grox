package org.grox.session

import org.grox.core.Config

import java.time.Duration

/**
 * Configuração da sessão HTTP: as chaves {@code grox.session.*} e, na falta delas, as do Spring Boot que as apps
 * Grails usam com o Spring Session ({@code spring.session.*}, {@code spring.data.redis.*} ou o legado
 * {@code spring.redis.*}, {@code server.servlet.session.*}). Assim uma app que guardava a sessão no Redis pelo
 * Spring Session continua guardando no Grox, sem configuração nova.
 */
class SessionConfig {

    static final String DEFAULT_COOKIE = 'GROXSESSIONID'
    static final int DEFAULT_TIMEOUT = 1800
    static final String DEFAULT_URL = 'redis://localhost:6379'

    /**
     * {@code grox.session.store}; senão {@code spring.session.store-type}; senão {@code redis} quando há
     * {@code spring.session.redis} (o Spring Session do Redis configurado); senão {@code memory}.
     */
    static String store(Config config) {
        String own = config.getProperty('grox.session.store', String)
        if (own) return own
        String type = config.getProperty('spring.session.store-type', String) ?: config.getProperty('spring.session.storeType', String)
        if (type) return type.toLowerCase() == 'redis' ? 'redis' : 'memory'
        config.get('spring.session.redis') instanceof Map ? 'redis' : 'memory'
    }

    /** {@code grox.session.redis.url}; senão {@code spring.data.redis.*} (ou {@code spring.redis.*}). */
    static String redisUrl(Config config) {
        String own = config.getProperty('grox.session.redis.url', String)
        if (own) return own
        for (String base : ['spring.data.redis', 'spring.redis']) {
            String url = config.getProperty(base + '.url', String)
            if (url) return url
            String host = config.getProperty(base + '.host', String)
            if (host) return buildUrl(host, config.getProperty(base + '.port', String),
                    config.getProperty(base + '.username', String), config.getProperty(base + '.password', String),
                    config.getProperty(base + '.database', String), ssl(config, base))
        }
        DEFAULT_URL
    }

    /** De onde veio a configuração do Redis, para o log. */
    static String redisSource(Config config) {
        if (config.getProperty('grox.session.redis.url', String)) return 'grox.session.redis.url'
        for (String base : ['spring.data.redis', 'spring.redis']) {
            if (config.getProperty(base + '.url', String) || config.getProperty(base + '.host', String)) return base
        }
        'padrão'
    }

    private static boolean ssl(Config config, String base) {
        Object v = config.get(base + '.ssl.enabled') ?: config.get(base + '.ssl') ?: config.get(base + '.useSSL')
        v != null && !(v instanceof Map) && v.toString().toBoolean()
    }

    static String buildUrl(String host, String port, String user, String password, String database, boolean ssl) {
        StringBuilder sb = new StringBuilder(ssl ? 'rediss://' : 'redis://')
        if (password) {
            if (user) sb << enc(user)
            sb << ':' << enc(password) << '@'
        }
        sb << host << ':' << (port ?: '6379')
        if (database && database != '0') sb << '/' << database
        sb.toString()
    }

    private static String enc(String s) {
        URLEncoder.encode(s, 'UTF-8').replace('+', '%20')
    }

    /** A URL sem a senha, para o log. */
    static String masked(String url) {
        url?.replaceAll(/\/\/([^@\/]*)@/, '//***@')
    }

    static String cookieName(Config config) {
        config.getProperty('grox.session.cookieName', String) ?: config.getProperty('server.servlet.session.cookie.name', String) ?: DEFAULT_COOKIE
    }

    /** Segundos: {@code grox.session.timeout}; senão {@code spring.session.timeout} ou {@code server.servlet.session.timeout}. */
    static int timeout(Config config) {
        Object own = config.get('grox.session.timeout')
        if (own != null && !(own instanceof Map)) return own.toString().trim().toInteger()
        for (String key : ['spring.session.timeout', 'server.servlet.session.timeout']) {
            Object v = config.get(key)
            if (v != null && !(v instanceof Map) && v.toString().trim()) return seconds(v.toString())
        }
        DEFAULT_TIMEOUT
    }

    /** Duração do Spring ({@code 60m}, {@code 1h}, {@code 30s}, {@code 1d}, {@code PT1H}, ou segundos). */
    static int seconds(String text) {
        String t = text.trim()
        if (t ==~ /\d+/) return t.toInteger()
        if (t.toUpperCase().startsWith('P')) return (int) Duration.parse(t.toUpperCase()).seconds
        def m = t =~ /^(\d+)\s*(ns|us|ms|s|m|h|d)$/
        if (!m.matches()) throw new IllegalArgumentException("duração inválida para a sessão: ${text}")
        long n = m.group(1).toLong()
        Map<String, Long> unit = [s: 1L, m: 60L, h: 3600L, d: 86400L]
        String u = m.group(2)
        u == 'ms' ? (int) n.intdiv(1000) : unit.containsKey(u) ? (int) (n * unit[u]) : 0
    }
}
