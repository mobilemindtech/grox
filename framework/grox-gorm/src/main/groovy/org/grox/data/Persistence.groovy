package org.grox.data

import org.hibernate.Session
import org.hibernate.Transaction

/**
 * Sessão Hibernate corrente via {@link ScopedValue}: uma por invocação de action (inclui a
 * renderização da view, então lazy loading funciona) e propagada às chamadas de
 * services-ator (quem chama fica bloqueado, logo a sessão nunca é usada em paralelo).
 */
class Persistence {

    /** Sessão aberta sob demanda: actions que não usam o banco não pagam a abertura. */
    static class SessionHolder {
        private Session session
        private final Closure<Session> opener
        TransactionStatus status
        /**
         * Sessões de outros tenants abertas por {@code Tenants.withId} durante uma requisição, uma por tenant,
         * mantidas até o fim dela (a view usa as entidades carregadas no bloco). Null fora de requisição: lá a
         * sessão do bloco fecha no fim dele, e um job que percorre os tenants não acumula sessões.
         */
        final Map<Object, Session> tenantSessions

        SessionHolder(Session session, Map<Object, Session> tenantSessions = null) {
            this.session = session
            this.opener = null
            this.tenantSessions = tenantSessions
        }

        SessionHolder(Closure<Session> opener, boolean keepTenantSessions = false) {
            this.opener = opener
            this.tenantSessions = keepTenantSessions ? new LinkedHashMap<Object, Session>() : null
        }

        Session getSession() {
            if (session == null) session = opener.call()
            session
        }

        boolean isOpened() {
            session != null
        }

        void closeIfOpened() {
            if (session?.open) session.close()
            if (tenantSessions) {
                for (Session s : tenantSessions.values()) if (s.open) s.close()
                tenantSessions.clear()
            }
        }
    }

    static final ScopedValue<SessionHolder> CURRENT = ScopedValue.newInstance()
    static volatile Datastore datastore

    @groovy.transform.CompileStatic
    static boolean isAvailable() {
        datastore != null
    }

    static Datastore requireDatastore() {
        if (datastore == null) throw new IllegalStateException('Camada de dados não inicializada: nenhuma domain class ou dataSource configurado')
        datastore
    }

    @groovy.transform.CompileStatic
    static SessionHolder currentHolder() {
        CURRENT.bound ? CURRENT.get() : null
    }

    static Session currentSession() {
        if (!CURRENT.bound) throw new IllegalStateException('Nenhuma sessão ativa: use withSession { }')
        CURRENT.get().session
    }

    /** Executa com a sessão corrente ou abre (e fecha) uma. */
    @groovy.transform.CompileStatic
    static <T> T withSession(Closure<T> body) {
        if (CURRENT.bound) return callWith(body, CURRENT.get().session)
        withNewSession(body)
    }

    static <T> T withNewSession(Closure<T> body) {
        Session s = requireDatastore().sessionFactory.openSession()
        try {
            def holder = new SessionHolder(s)
            return org.grox.core.Scoped.where(CURRENT, holder, { -> callWith(body, s) })
        } finally {
            if (s.open) s.close()
        }
    }

    /** Sessão preguiçosa vinculada durante a action (e o BootStrap), se houver camada de dados. */
    /**
     * Executa com uma sessão própria (aberta sob demanda e fechada ao final), sem usar a
     * sessão da requisição. Usado para resolver o tenant: o resolver pode consultar o
     * banco (ex.: usuário logado) enquanto a sessão da requisição ainda está sendo aberta.
     */
    static <T> T withIsolatedSession(Closure<T> body) {
        if (!available) return body.call()
        def holder = new SessionHolder({ -> requireDatastore().sessionFactory.openSession() })
        try {
            return org.grox.core.Scoped.where(CURRENT, holder, body)
        } finally {
            holder.closeIfOpened()
        }
    }

    static <T> T withSessionIfAvailable(Closure<T> body) {
        sessionIfAvailable(false, body)
    }

    /**
     * Sessão de uma requisição (action ou rota, incluindo a view): como {@link #withSessionIfAvailable}, e as
     * sessões de outros tenants abertas por {@code Tenants.withId} ficam abertas até o fim dela, como a sessão
     * do open session in view do Grails (lazy loading na view de uma entidade carregada no bloco).
     */
    static <T> T withRequestSession(Closure<T> body) {
        sessionIfAvailable(true, body)
    }

    /**
     * Fim da action (antes da view): com {@code hibernate.flush.mode: AUTO}, grava o que mudou sem {@code save()}, como o
     * {@code GrailsOpenSessionInViewInterceptor}. Quem chama só o faz se a action não lançou exceção.
     */
    static void flushRequest() {
        SessionHolder holder = currentHolder()
        if (holder == null || !holder.opened || !datastore?.flushRequests) return
        Session s = holder.session
        if (!s.open || s.hibernateFlushMode == org.hibernate.FlushMode.MANUAL) return
        if (datastore.writeOutsideTransaction) GormInstanceApi.flush(s)
        else withTransaction { }
    }

    private static <T> T sessionIfAvailable(boolean request, Closure<T> body) {
        if (!available || CURRENT.bound) return body.call()
        def holder = new SessionHolder({ -> requireDatastore().sessionFactory.openSession() }, request)
        try {
            return org.grox.core.Scoped.where(CURRENT, holder, body)
        } finally {
            holder.closeIfOpened()
        }
    }

    /**
     * Executa com uma sessão de outro tenant (chamado por {@code Tenants.withId} com o tenant forçado já
     * vinculado, que a sessão fixa na abertura). Numa requisição, a sessão é aberta uma vez por tenant e fecha
     * no fim da requisição; fora dela, fecha no fim do bloco.
     */
    static <T> T withTenantSession(Object tenant, Closure<T> body) {
        Map<Object, Session> keep = currentHolder()?.tenantSessions
        if (keep == null) return withNewSession(body)
        Session s = keep.get(tenant)
        if (s == null || !s.open) {
            s = requireDatastore().sessionFactory.openSession()
            keep.put(tenant, s)
        }
        def holder = new SessionHolder(s, keep)
        org.grox.core.Scoped.where(CURRENT, holder, { -> callWith(body, s) })
    }

    /** Vincula a sessão de quem chamou (propagação para services-ator). */
    static <T> T bind(SessionHolder holder, Closure<T> body) {
        if (holder == null || (CURRENT.bound && CURRENT.get().is(holder))) return body.call()
        org.grox.core.Scoped.where(CURRENT, holder, body)
    }

    /**
     * Como o Spring: violação de restrição no banco ({@code ConstraintViolationException} do Hibernate, também como
     * causa) vira {@code DataIntegrityViolationException}, que o código Grails costuma capturar.
     */
    static RuntimeException translate(RuntimeException e) {
        for (Throwable c = e; c != null; c = c.cause) {
            if (c instanceof org.hibernate.exception.ConstraintViolationException) {
                return new org.springframework.dao.DataIntegrityViolationException(c.message, e)
            }
            if (c.cause.is(c)) break
        }
        e
    }

    /** Commit com a tradução das violações de restrição (o flush do commit executa o SQL pendente). */
    static void commit(Transaction tx) {
        try {
            tx.commit()
        } catch (RuntimeException e) {
            throw translate(e)
        }
    }

    /** Participa da transação corrente ou abre uma nova (commit no fim, rollback em exceção). */
    static <T> T withTransaction(Closure<T> body) {
        withSession { Session s ->
            SessionHolder holder = CURRENT.get()
            Transaction tx = s.transaction
            if (tx.active) {
                // participa: uma exceção marca a transação inteira (no Spring/Grails, a externa não faz commit parcial)
                def inner = new TransactionStatus(parent: holder.status ?: (holder.status = new TransactionStatus()))
                try {
                    return callWith(body, inner)
                } catch (Throwable t) {
                    inner.markGlobalRollback()
                    throw t
                }
            }
            def status = new TransactionStatus(newTransaction: true)
            holder.status = status
            tx.begin()
            try {
                T result = callWith(body, status)
                if (status.rollbackOnly) {
                    tx.rollback()
                    if (status.globalRollbackOnly) throw new org.springframework.transaction.UnexpectedRollbackException(TransactionStatus.UNEXPECTED_ROLLBACK)
                } else {
                    commit(tx)
                }
                return result
            } catch (Throwable t) {
                if (tx.active) tx.rollback()
                throw t
            } finally {
                holder.status = null
            }
        }
    }

    /**
     * {@code withTransaction(propagationBehavior: ..., readOnly: ...) { }} do GORM, com as constantes de
     * {@code TransactionDefinition}: mesmo comportamento do {@code @Transactional(propagation, readOnly)} (ver
     * {@link #withPropagation}). {@code isolationLevel} e {@code timeout} são aceitos e ignorados.
     */
    static <T> T withTransaction(Map definition, Closure<T> body) {
        def p = definition?.propagationBehavior
        int value = p == null ? org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRED : (p as int)
        def propagation = org.springframework.transaction.annotation.Propagation.values().find { it.value == value }
        if (propagation == null) throw new IllegalArgumentException("withTransaction: propagationBehavior ${p} inválido")
        (T) withPropagation(propagation, definition?.readOnly as boolean, 'withTransaction', body)
    }

    /**
     * Transação com a propagação do Spring, para o {@code @Transactional} e o {@code withTransaction(Map)}:
     * REQUIRED abre ou participa; REQUIRES_NEW roda em sessão e transação novas; SUPPORTS, NOT_SUPPORTED e
     * NEVER não abrem transação; MANDATORY exige uma em andamento; NESTED age como REQUIRED. {@code readOnly} vale
     * para a transação aberta aqui: sessão em {@code FlushMode.MANUAL} e entidades carregadas como somente
     * leitura, como no {@code HibernateTransactionManager}; participando de uma já aberta, vale o modo dela.
     */
    static Object withPropagation(org.springframework.transaction.annotation.Propagation propagation, boolean readOnly, String where, Closure body) {
        if (!available) return body.call()
        switch (propagation) {
            case org.springframework.transaction.annotation.Propagation.REQUIRES_NEW: return withNewTransaction(body)
            case org.springframework.transaction.annotation.Propagation.SUPPORTS:
            case org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED:
            case org.springframework.transaction.annotation.Propagation.NEVER: return body.call()
            case org.springframework.transaction.annotation.Propagation.MANDATORY:
                if (currentHolder()?.status == null) {
                    throw new org.springframework.transaction.TransactionException("${where}: propagação MANDATORY sem transação em andamento")
                }
                return body.call()
            default: return readOnly ? readOnlyTransaction(body) : withTransaction(body)
        }
    }

    private static Object readOnlyTransaction(Closure body) {
        withSession { Session s ->
            if (s.transaction.active) return withTransaction(body)
            org.hibernate.FlushMode mode = s.hibernateFlushMode
            boolean defaultReadOnly = s.defaultReadOnly
            s.hibernateFlushMode = org.hibernate.FlushMode.MANUAL
            s.defaultReadOnly = true
            try {
                return withTransaction(body)
            } finally {
                s.hibernateFlushMode = mode
                s.defaultReadOnly = defaultReadOnly
            }
        }
    }

    static <T> T withNewTransaction(Closure<T> body) {
        withNewSession { withTransaction(body) }
    }

    @groovy.transform.CompileStatic
    private static <T> T callWith(Closure<T> body, Object arg) {
        body.maximumNumberOfParameters == 0 ? body.call() : body.call(arg)
    }
}
