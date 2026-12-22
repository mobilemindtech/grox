package org.grox.security

import groovy.transform.CompileStatic
import groovy.util.logging.Slf4j
import io.lettuce.core.KeyScanCursor
import io.lettuce.core.RedisClient
import io.lettuce.core.ScanArgs
import io.lettuce.core.ScanCursor
import io.lettuce.core.api.StatefulRedisConnection
import io.lettuce.core.api.sync.RedisCommands

import java.util.concurrent.ConcurrentHashMap

/**
 * Bloqueio de login por senha errada (form, REST e Basic). Conta as falhas por (IP, usuário) e por usuário
 * numa janela ({@code windowSeconds}); a falha que atinge o limite bloqueia aquele par, ou o usuário, por
 * {@code lockSeconds} a partir dali. Bloqueado, o login é recusado sem conferir a senha (o bcrypt é caro:
 * sem isto, força bruta vira DoS de CPU), mesmo com a senha certa. Login certo zera as falhas do usuário.
 * Não há limite só por IP: atrás de proxy todos chegam com o mesmo endereço. O usuário é o texto digitado
 * (sem diferenciar maiúsculas), exista ou não: um usuário inexistente se comporta como um real.
 *
 * Guardado em memória (por nó) ou no Redis (compartilhado entre os nós e entre reinícios). Se o Redis falhar,
 * o login segue sem bloqueio: um erro da infraestrutura nunca impede o acesso.
 */
@Slf4j
@CompileStatic
class LoginThrottle implements AutoCloseable {

    final int maxPerIpAndUser
    final int maxPerUser
    final int windowSeconds
    final int lockSeconds
    final Store store

    LoginThrottle(int maxPerIpAndUser, int maxPerUser, int windowSeconds, int lockSeconds = windowSeconds, Store store = null) {
        this.maxPerIpAndUser = maxPerIpAndUser
        this.maxPerUser = maxPerUser
        this.windowSeconds = Math.max(1, windowSeconds)
        this.lockSeconds = Math.max(1, lockSeconds)
        this.store = store ?: new MemoryStore()
    }

    /** O menor limite ativo (para a mensagem: "depois de {1} tentativas"). */
    int getMaxAttempts() {
        List<Integer> ativos = [maxPerIpAndUser, maxPerUser].findAll { int n -> n > 0 }
        ativos ? ativos.min() : 0
    }

    /** Duração do bloqueio em minutos, arredondada para cima (para a mensagem: "bloqueado por {0} minutos"). */
    long getLockMinutes() {
        (long) Math.ceil(lockSeconds / 60.0d)
    }

    /** @return segundos até poder tentar de novo, ou 0 se liberado */
    long retryAfter(String ip, String username) {
        safe(0L) { Math.max(store.ttl(LOCK + pairKey(ip, username)), store.ttl(LOCK + userKey(username))) }
    }

    void failed(String ip, String username) {
        safe(null) {
            count(pairKey(ip, username), maxPerIpAndUser, ip, username)
            count(userKey(username), maxPerUser, ip, username)
            null
        }
    }

    /** Login certo zera as falhas do usuário (de qualquer IP) e as daquele IP. */
    void succeeded(String ip, String username) {
        safe(null) {
            store.delete([FAIL + pairKey(ip, username), FAIL + userKey(username)])
            null
        }
    }

    /**
     * Bloqueios ativos, o mais longo primeiro: {@code [username:, ip:, secondsLeft:]} ({@code ip} null no bloqueio
     * do usuário, que vale para qualquer IP). Erro do Redis sobe, para a tela mostrar.
     */
    List<Map<String, Object>> locked() {
        store.locks(LOCK).collect { String key, Long ttl ->
            boolean pair = key.startsWith('p:')
            String rest = key.substring(2)
            int bar = rest.indexOf('|')
            [username: pair ? rest.substring(bar + 1) : rest, ip: pair ? rest.substring(0, bar) : null, secondsLeft: ttl] as Map<String, Object>
        }.sort { Map m -> -(m.secondsLeft as long) }
    }

    /**
     * Liberação manual: tira os bloqueios e zera as falhas do usuário (de qualquer IP).
     * @return true se havia bloqueio. Erro do Redis sobe, para a tela mostrar.
     */
    boolean unlock(String username) {
        String u = (username ?: '').toLowerCase()
        List<String> keys = store.locks(LOCK).keySet().findAll { String k -> k == 'u:' + u || (k.startsWith('p:') && k.endsWith('|' + u)) }
                .collect { String k -> LOCK + k }
        store.delete(keys + [FAIL + userKey(u)] + store.keys(FAIL + 'p:').findAll { String k -> k.endsWith('|' + u) }.collect { String k -> FAIL + k })
        if (keys) log.warn("Login de '${u}' liberado manualmente")
        !keys.isEmpty()
    }

    @Override
    void close() {
        store.close()
    }

    private void count(String key, int max, String ip, String username) {
        if (max <= 0) return
        long n = store.increment(FAIL + key, windowSeconds)
        if (n < max) return
        store.lock(LOCK + key, lockSeconds)
        store.delete([FAIL + key])
        log.warn("Login de '${(username ?: '').toLowerCase()}' bloqueado por ${lockSeconds}s depois de ${n} senhas erradas" +
                (key.startsWith('p:') ? " do IP ${ip ?: '?'}" : ''))
    }

    private <T> T safe(T fallback, Closure<T> action) {
        try {
            action.call()
        } catch (Exception e) {
            log.error("Bloqueio de login: falha no armazenamento (${e.message}); o login segue sem bloqueio")
            fallback
        }
    }

    static final String FAIL = 'f:'
    static final String LOCK = 'l:'

    private static String userKey(String username) {
        'u:' + (username ?: '').toLowerCase()
    }

    private static String pairKey(String ip, String username) {
        'p:' + (ip ?: '?') + '|' + (username ?: '').toLowerCase()
    }

    /** Contadores com prazo e bloqueios com prazo. */
    static interface Store extends AutoCloseable {
        /** Soma 1; a primeira falha abre a janela de {@code windowSeconds}. */
        long increment(String key, int windowSeconds)

        void lock(String key, int seconds)

        /** Segundos que faltam, ou 0 se não existe. */
        long ttl(String key)

        void delete(Collection<String> keys)

        /** Chaves com o prefixo (sem ele) e os segundos que faltam. */
        Map<String, Long> locks(String prefix)

        /** Chaves com o prefixo, sem ele. */
        List<String> keys(String prefix)
    }

    /** Em memória, por nó. */
    static class MemoryStore implements Store {
        static final int MAX_KEYS = 100_000
        private final Map<String, long[]> entries = new ConcurrentHashMap<>()   // [expira em ms, contagem]

        @Override
        long increment(String key, int windowSeconds) {
            long now = System.currentTimeMillis()
            if (entries.size() > MAX_KEYS) entries.values().removeIf { long[] e -> e[0] <= now }
            entries.compute(key) { String k, long[] e -> e == null || e[0] <= now ? [now + windowSeconds * 1000L, 1L] as long[] : [e[0], e[1] + 1] as long[] }[1]
        }

        @Override
        void lock(String key, int seconds) {
            entries.put(key, [System.currentTimeMillis() + seconds * 1000L, 0L] as long[])
        }

        @Override
        long ttl(String key) {
            long[] e = entries.get(key)
            long left = e == null ? 0 : e[0] - System.currentTimeMillis()
            left <= 0 ? 0L : (long) Math.ceil(left / 1000.0d)
        }

        @Override
        void delete(Collection<String> keys) {
            keys.each { String k -> entries.remove(k) }
        }

        @Override
        Map<String, Long> locks(String prefix) {
            Map<String, Long> r = [:]
            entries.keySet().findAll { String k -> k.startsWith(prefix) }.each { String k ->
                long t = ttl(k)
                if (t > 0) r[k.substring(prefix.length())] = t
            }
            r
        }

        @Override
        List<String> keys(String prefix) {
            entries.keySet().findAll { String k -> k.startsWith(prefix) }.collect { String k -> k.substring(prefix.length()) }
        }

        @Override
        void close() {
        }
    }

    /** No Redis, compartilhado entre os nós: chaves {@code <keyPrefix>f:...} e {@code <keyPrefix>l:...} com EXPIRE. */
    static class RedisStore implements Store {
        final String url
        final String keyPrefix
        private RedisClient client
        private StatefulRedisConnection<String, String> connection

        RedisStore(String url, String keyPrefix) {
            this.url = url
            this.keyPrefix = keyPrefix
        }

        /** Conecta na primeira operação (o Redis fora do ar não impede a subida) e reconecta depois de um erro. */
        private synchronized RedisCommands<String, String> redis() {
            if (connection == null || !connection.open) {
                connection?.close()
                if (client == null) client = RedisClient.create(url)
                connection = client.connect()
            }
            connection.sync()
        }

        @Override
        long increment(String key, int windowSeconds) {
            def r = redis()
            long n = r.incr(keyPrefix + key)
            // confere o prazo a cada vez: se um expire falhou antes, a chave não fica sem prazo
            if (n == 1L || r.ttl(keyPrefix + key) == -1L) r.expire(keyPrefix + key, windowSeconds)
            n
        }

        @Override
        void lock(String key, int seconds) {
            redis().setex(keyPrefix + key, seconds, System.currentTimeMillis().toString())
        }

        @Override
        long ttl(String key) {
            Long t = redis().ttl(keyPrefix + key)
            t != null && t > 0 ? t : 0L
        }

        @Override
        void delete(Collection<String> keys) {
            if (keys) redis().del(keys.collect { String k -> keyPrefix + k } as String[])
        }

        @Override
        Map<String, Long> locks(String prefix) {
            Map<String, Long> r = [:]
            keys(prefix).each { String k ->
                long t = ttl(prefix + k)
                if (t > 0) r[k] = t
            }
            r
        }

        /** SCAN, para não travar o Redis. */
        @Override
        List<String> keys(String prefix) {
            def r = redis()
            String full = keyPrefix + prefix
            List<String> found = []
            ScanCursor cursor = ScanCursor.INITIAL
            ScanArgs args = ScanArgs.Builder.matches(full.replaceAll(/([*?\[\]\\])/, '\\\\$1') + '*').limit(500)
            while (true) {
                KeyScanCursor<String> page = r.scan(cursor, args)
                page.keys.each { String k -> found << k.substring(full.length()) }
                if (page.finished) break
                cursor = page
            }
            found
        }

        @Override
        synchronized void close() {
            connection?.close()
            client?.shutdown()
        }
    }
}
