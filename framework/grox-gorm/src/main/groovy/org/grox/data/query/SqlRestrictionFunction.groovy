package org.grox.data.query

import groovy.transform.CompileStatic
import org.hibernate.boot.model.FunctionContributions
import org.hibernate.boot.model.FunctionContributor
import org.hibernate.dialect.function.SqlFunction
import org.hibernate.metamodel.model.domain.ReturnableType
import org.hibernate.query.sqm.function.AbstractSqmSelfRenderingFunctionDescriptor
import org.hibernate.query.sqm.produce.function.FunctionReturnTypeResolver
import org.hibernate.query.sqm.produce.function.StandardArgumentsValidators
import org.hibernate.query.sqm.produce.function.StandardFunctionReturnTypeResolvers
import org.hibernate.sql.ast.SqlAstTranslator
import org.hibernate.sql.ast.spi.SqlAppender
import org.hibernate.sql.ast.tree.SqlAstNode
import org.hibernate.type.StandardBasicTypes

/**
 * A função {@code sql()} do Hibernate com resultado booleano: a original não tem tipo e o HQL a recusa como condição.
 * Compará-la com {@code true} mudaria o SQL, e o banco deixaria de otimizar um {@code exists}.
 */
@CompileStatic
class SqlRestrictionFunction extends AbstractSqmSelfRenderingFunctionDescriptor {

    static final String NAME = 'grox_sql'

    private final SqlFunction sql = new SqlFunction()

    SqlRestrictionFunction(FunctionReturnTypeResolver resolver) {
        super(NAME, StandardArgumentsValidators.min(1), resolver, null)
    }

    @Override
    void render(SqlAppender appender, List<? extends SqlAstNode> args, ReturnableType<?> type, SqlAstTranslator<?> walker) {
        sql.render(appender, args, type, walker)
    }

    static final FunctionContributor CONTRIBUTOR = { FunctionContributions c ->
        def bool = c.typeConfiguration.basicTypeRegistry.resolve(StandardBasicTypes.BOOLEAN)
        c.functionRegistry.register(NAME, new SqlRestrictionFunction(StandardFunctionReturnTypeResolvers.invariant(bool)))
    } as FunctionContributor
}
