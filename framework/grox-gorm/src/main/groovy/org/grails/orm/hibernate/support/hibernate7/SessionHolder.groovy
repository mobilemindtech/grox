package org.grails.orm.hibernate.support.hibernate7

import org.hibernate.Session

/**
 * Compatibilidade com o {@code SessionHolder} do GORM para Hibernate 7: o que
 * {@code TransactionSynchronizationManager.getResource(sessionFactory)} devolve, com a sessão corrente.
 */
class SessionHolder {
    final Session session

    SessionHolder(Session session) { this.session = session }
}
