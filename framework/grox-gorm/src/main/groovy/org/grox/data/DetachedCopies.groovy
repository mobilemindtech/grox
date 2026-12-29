package org.grox.data

import jakarta.transaction.Status
import jakarta.transaction.Synchronization
import org.hibernate.Session

/**
 * Merge de instância destacada (carregada em outra sessão). O Hibernate grava uma cópia gerenciada e só incrementa a
 * versão dela, no flush; a instância de quem chamou ficava com a antiga, e o {@code save()} seguinte dava erro de
 * concorrência. No GORM a própria instância volta para a sessão. Aqui a versão é copiada de volta: depois do flush,
 * antes de um novo {@code save()} e no commit. No rollback, volta a que ela tinha, para uma nova tentativa.
 *
 * <p>Vale até o fim da transação (o registro sai do mapa ali, e a cópia não prende a sessão).
 */
@groovy.transform.CompileStatic
class DetachedCopies implements Synchronization {

    private static final Map<Object, DetachedCopies> BY_SESSION = Collections.synchronizedMap(new WeakHashMap<Object, DetachedCopies>())

    private static class Copy {
        DomainProperty version
        Object managed
        Object initial
    }

    private final Session session
    private final Map<Object, Copy> copies = new IdentityHashMap<Object, Copy>()

    private DetachedCopies(Session session) {
        this.session = session
    }

    /** {@code session.merge(entity)}, com a versão devolvida a {@code entity} quando o flush a incrementar. */
    static Object merge(Session s, DomainClass d, Object entity) {
        if (d.version == null || !s.transaction.active) return s.merge(entity)
        DetachedCopies c = BY_SESSION.get(s)
        c?.sync(entity)   // auto flush desde o último save()
        Object initial = d.version.get(entity)
        Object managed = s.merge(entity)
        if (c == null) {
            c = new DetachedCopies(s)
            s.transaction.registerSynchronization(c)
            BY_SESSION.put(s, c)
        }
        Copy previous = c.copies.get(entity)
        if (previous == null) c.copies.put(entity, new Copy(version: d.version, managed: managed, initial: initial))
        else previous.managed = managed
        managed
    }

    /** Depois de um flush: a instância fica com a versão gravada. */
    static void flushed(Session s) {
        BY_SESSION.get(s)?.syncAll()
    }

    private void syncAll() {
        for (Object entity : copies.keySet()) sync(entity)
    }

    private void sync(Object entity) {
        Copy c = copies.get(entity)
        if (c != null) c.version.set(entity, c.version.get(c.managed))
    }

    @Override
    void beforeCompletion() { }

    @Override
    void afterCompletion(int status) {
        BY_SESSION.remove(session)
        if (status == Status.STATUS_COMMITTED) syncAll()
        else copies.each { Object entity, Copy c -> c.version.set(entity, c.initial) }
    }
}
