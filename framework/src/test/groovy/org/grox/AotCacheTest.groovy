package org.grox

import org.grox.core.AotCache
import org.junit.jupiter.api.Test

class AotCacheTest {

    @Test
    void 'situação do AOT cache no log de subida'() {
        def maps = ['21001000-29a78000 rw-p 00001000 00:29 30143     /app/lib/grox.aot', '7f00-7f10 r-xp 0 0:0 0 /lib/libc.so']
        def args = ['-Xmx1g', '-XX:AOTCache=/app/lib/grox.aot']

        assert AotCache.status(args, maps).with { text.startsWith('em uso') && !refused }
        // a JVM recusou: o arquivo não fica mapeado
        assert AotCache.status(args, [maps[1]]).with { text.startsWith('recusado') && refused }
        assert AotCache.status(['-Xmx1g'], maps).with { text.startsWith('não usado') && !refused }
        // fora do Linux não há como saber
        assert AotCache.status(args, null).with { text.startsWith('configurado') && !refused }
        // esta JVM de testes roda sem o cache
        assert !AotCache.current().refused
    }
}
