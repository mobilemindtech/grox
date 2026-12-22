package org.grox.data

import groovy.transform.CompileStatic
import org.hibernate.SharedSessionContract
import org.hibernate.query.NativeQuery

/**
 * Compatibilidade com a API do Hibernate 5 que o Grails ainda expõe e o Hibernate 6+ removeu.
 * {@code session.createSQLQuery(sql)} vira {@code createNativeQuery(sql)}: a {@link NativeQuery}
 * tem os mesmos {@code setParameter}, {@code setParameterList}, {@code list}, {@code uniqueResult},
 * {@code executeUpdate}, {@code setMaxResults} e {@code setFirstResult}; as linhas de várias colunas
 * continuam vindo como {@code Object[]}.
 */
@CompileStatic
class HibernateExtensions {

    static NativeQuery createSQLQuery(SharedSessionContract self, String sql) {
        self.createNativeQuery(sql)
    }
}
