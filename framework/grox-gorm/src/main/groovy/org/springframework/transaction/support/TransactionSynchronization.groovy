package org.springframework.transaction.support

/**
 * Compatibilidade com o {@code TransactionSynchronization} do Spring: callbacks do fim da transação corrente,
 * registrados por {@link TransactionSynchronizationManager#registerSynchronization}. Todos os métodos têm
 * implementação vazia; sobreponha só os que usar (o comum é {@code afterCommit}).
 */
interface TransactionSynchronization {
    int STATUS_COMMITTED = 0
    int STATUS_ROLLED_BACK = 1
    int STATUS_UNKNOWN = 2

    /** Antes do commit (não é chamado no rollback). */
    default void beforeCommit(boolean readOnly) {}

    /** Antes do fim da transação. */
    default void beforeCompletion() {}

    /** Depois do commit: a transação original já terminou; para gravar, abra uma nova ({@code withNewTransaction}). */
    default void afterCommit() {}

    /** Depois do commit ou do rollback, com {@link #STATUS_COMMITTED} ou {@link #STATUS_ROLLED_BACK}. */
    default void afterCompletion(int status) {}
}
