package org.springframework.transaction.support

import org.grox.data.Persistence
import org.hibernate.Session

/**
 * Compatibilidade com o {@code TransactionSynchronizationManager} do Spring, só no que o código das apps usa:
 * saber se há transação em andamento e registrar callbacks do fim dela ({@link TransactionSynchronization}),
 * sobre a sincronização da transação do Hibernate da sessão corrente.
 */
class TransactionSynchronizationManager {

    /** Há transação em andamento na sessão corrente (é possível registrar sincronizações). */
    static boolean isSynchronizationActive() {
        Session s = Persistence.currentHolder()?.session
        s != null && s.open && s.transaction.active
    }

    /** Mesmo que {@link #isSynchronizationActive()}: o Grox não separa as duas coisas. */
    static boolean isActualTransactionActive() { synchronizationActive }

    /**
     * {@code getResource(sessionFactory)}: um {@code SessionHolder} do GORM com a sessão corrente (vinculada ao
     * escopo, não à thread). Para qualquer outra chave, {@code null}: o Grox não vincula recursos à thread.
     */
    static Object getResource(Object key) {
        Session s = Persistence.currentHolder()?.session
        if (s == null || key == null || !isSessionFactory(key)) return null
        new org.grails.orm.hibernate.support.hibernate7.SessionHolder(s)
    }

    static boolean hasResource(Object key) { getResource(key) != null }

    /**
     * Sempre vazio: no Grox, sessão, transação e tenant ficam em {@code ScopedValue} e somem com o escopo, então
     * não há recurso preso na thread entre requisições (o que filtros de limpeza do Spring procuram).
     */
    static Map<Object, Object> getResourceMap() { Collections.emptyMap() }

    /** Sem efeito: nada é vinculado à thread. */
    static Object unbindResourceIfPossible(Object key) { null }

    static String getCurrentTransactionName() { null }

    /** Os setters e o {@code clear()} do estado da thread são aceitos e ignorados (não há estado na thread). */
    static void setCurrentTransactionName(String name) {}

    static void setCurrentTransactionReadOnly(boolean readOnly) {}

    static void setCurrentTransactionIsolationLevel(Integer level) {}

    static void setActualTransactionActive(boolean active) {}

    static void clear() {}

    private static boolean isSessionFactory(Object key) {
        key instanceof org.hibernate.SessionFactory || key instanceof org.grox.data.SessionFactoryBean || key instanceof org.grox.data.Datastore
    }

    /** Registra os callbacks na transação corrente; sem transação, {@code IllegalStateException}, como no Spring. */
    static void registerSynchronization(TransactionSynchronization synchronization) {
        if (synchronization == null) throw new IllegalArgumentException('TransactionSynchronization não pode ser null')
        if (!synchronizationActive) throw new IllegalStateException('Transaction synchronization is not active')
        Persistence.currentHolder().session.transaction.registerSynchronization(new jakarta.transaction.Synchronization() {
            @Override
            void beforeCompletion() {
                // o Hibernate só chama o beforeCompletion no caminho do commit
                synchronization.beforeCommit(false)
                synchronization.beforeCompletion()
            }

            @Override
            void afterCompletion(int status) {
                boolean committed = status == jakarta.transaction.Status.STATUS_COMMITTED
                if (committed) synchronization.afterCommit()
                synchronization.afterCompletion(committed ? TransactionSynchronization.STATUS_COMMITTED : TransactionSynchronization.STATUS_ROLLED_BACK)
            }
        })
    }
}
