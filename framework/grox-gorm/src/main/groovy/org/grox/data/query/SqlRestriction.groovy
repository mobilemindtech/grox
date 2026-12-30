package org.grox.data.query

import groovy.transform.CompileStatic
import jakarta.persistence.criteria.Expression
import jakarta.persistence.criteria.Predicate
import org.grox.data.DomainClass
import org.grox.data.Persistence
import org.hibernate.query.criteria.HibernateCriteriaBuilder
import org.hibernate.engine.spi.SessionFactoryImplementor
import org.hibernate.persister.entity.EntityPersister

import java.util.regex.Matcher
import java.util.regex.Pattern

/**
 * {@code sqlRestriction} da Criteria: um trecho de SQL nativo, passado por {@link SqlRestrictionFunction}. Cada
 * {@code {alias}.coluna} vira o caminho da propriedade dessa coluna, e cada {@code ?}, um parâmetro.
 */
@CompileStatic
class SqlRestriction implements Criterion {

    private static final Pattern TOKEN = Pattern.compile(/\{alias\}\.[`"]?(\w+)[`"]?|\?/)

    final String sql
    /** Na ordem dos {@code ?} de {@link #sql}: caminho de propriedade ou valor. */
    private final List<Object[]> args = []

    SqlRestriction(DomainClass domain, String prefix, String text, List values) {
        Matcher m = TOKEN.matcher(text)
        StringBuilder sb = new StringBuilder()
        int next = 0
        while (m.find()) {
            String column = m.group(1)
            if (column != null) {
                args.add([true, prefix + propertyOf(domain, column)] as Object[])
            } else {
                if (next >= values.size()) throw new IllegalArgumentException("sqlRestriction: faltam valores para os ? de: ${text.trim()}")
                Object v = values[next++]
                args.add([false, v instanceof GString ? v.toString() : v] as Object[])
            }
            m.appendReplacement(sb, '?')
        }
        m.appendTail(sb)
        if (next < values.size()) throw new IllegalArgumentException("sqlRestriction: valores a mais para: ${text.trim()}")
        if (sb.indexOf('{alias}') >= 0) throw new IllegalArgumentException("sqlRestriction: {alias} precisa de uma coluna: ${text.trim()}")
        this.sql = '(' + sb.toString().trim() + ')'
    }

    /** A propriedade (ou {@code propriedade.id}, na chave estrangeira) mapeada na coluna. */
    private static String propertyOf(DomainClass domain, String column) {
        EntityPersister p = (EntityPersister) Persistence.withSession { org.hibernate.Session s ->
            s.sessionFactory.unwrap(SessionFactoryImplementor).mappingMetamodel.getEntityDescriptor(domain.type)
        }
        if (same(p.identifierColumnNames, column)) return p.identifierPropertyName
        for (String name : p.propertyNames) {
            if (!same(p.getPropertyColumnNames(name), column)) continue
            org.grox.data.DomainProperty prop = domain.getAt(name)
            return prop != null && prop.association ? name + '.id' : name
        }
        throw new IllegalArgumentException("sqlRestriction: a coluna ${column} não é de ${domain.name}")
    }

    private static boolean same(String[] columns, String column) {
        columns != null && columns.length == 1 && columns[0] != null && columns[0].replaceAll(/[`"]/, '').equalsIgnoreCase(column)
    }

    @Override
    Predicate toPredicate(QueryContext qc) {
        HibernateCriteriaBuilder cb = (HibernateCriteriaBuilder) qc.cb
        Expression[] es = args.collect { Object[] a -> a[0] ? (Expression) qc.path((String) a[1]) : (Expression) cb.value(a[1]) } as Expression[]
        cb.isTrue(cb.function(SqlRestrictionFunction.NAME, Boolean, ([cb.literal(sql)] as List<Expression>) + es.toList() as Expression[]))
    }

    @Override
    String toHql(HqlQuery h) {
        StringBuilder sb = new StringBuilder(SqlRestrictionFunction.NAME).append("('").append(sql.replace("'", "''")).append("'")
        for (Object[] a : args) sb.append(', ').append(a[0] ? h.path((String) a[1]) : h.param(a[1]))
        sb.append(')').toString()
    }
}
