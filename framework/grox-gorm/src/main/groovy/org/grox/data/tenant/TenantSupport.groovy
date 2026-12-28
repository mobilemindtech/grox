package org.grox.data.tenant

import grails.gorm.multitenancy.Tenants
import org.grox.data.DomainClass
import org.grox.data.DomainProperty
import org.grox.data.Persistence
import org.grox.data.binding.DataBinder
import org.grails.datastore.mapping.multitenancy.TenantResolver
import org.grails.datastore.mapping.multitenancy.exceptions.TenantNotFoundException
import org.hibernate.Session
import org.hibernate.context.spi.CurrentTenantIdentifierResolver

/**
 * Ponte entre a API de tenants do GORM e o multi-tenancy nativo do Hibernate (@TenantId).
 * O Hibernate exige um identificador em toda sessão: sem tenant usa-se um valor sentinela
 * que não casa com nenhum registro, e as APIs do GORM lançam TenantNotFoundException.
 */
class TenantSupport {

    static final Object ROOT = new Object() {
        String toString() { 'ROOT' }
    }

    private static final ThreadLocal<Boolean> RESOLVING = ThreadLocal.withInitial { false }

    static volatile TenantResolver resolver
    static volatile Class<?> tenantType = String
    /** Sentinelas convertidos para o tipo do tenant uma vez (o {@link #hibernateTenant} roda a cada sessão). */
    private static volatile Object root = '__grox_root__'
    private static volatile Object noTenant = '__grox_no_tenant__'

    static void configure(TenantResolver r, Class<?> type) {
        resolver = r
        tenantType = type ?: String
        sentinelas()
    }

    static void reset() {
        resolver = null
        tenantType = String
        sentinelas()
    }

    private static void sentinelas() {
        root = tenantType.is(String) ? '__grox_root__' : DataBinder.convert('-1', tenantType)
        noTenant = tenantType.is(String) ? '__grox_no_tenant__' : DataBinder.convert('-2', tenantType)
    }

    static Serializable resolve() {
        if (resolver == null) throw new TenantNotFoundException('Multi-tenancy não configurado (grails.gorm.multiTenancy)')
        convert(resolver.resolveTenantIdentifier())
    }

    @groovy.transform.CompileStatic
    static Serializable convert(Object id) {
        if (id == null || tenantType.isInstance(id)) return (Serializable) id
        Object v = DataBinder.convert(id.toString(), tenantType)
        if (v == null) throw new TenantNotFoundException("tenant inválido para ${tenantType.simpleName}: ${id}")
        (Serializable) v
    }

    @groovy.transform.CompileStatic
    static Object rootValue() {
        root
    }

    @groovy.transform.CompileStatic
    static Object noTenantValue() {
        noTenant
    }

    /** Valor que o Hibernate recebe para o contexto atual (a cada sessão aberta: estático). */
    @groovy.transform.CompileStatic
    static Object hibernateTenant() {
        if (Tenants.CURRENT.bound) {
            Object v = Tenants.CURRENT.get()
            return v.is(ROOT) ? rootValue() : v
        }
        if (resolver == null) return noTenantValue()
        // caminho comum sem exceções (abertura de sessão acontece a cada requisição)
        if (resolver instanceof OptionalTenantResolver) {
            Serializable t = ((OptionalTenantResolver) resolver).resolveTenantIdentifierOrNull()
            return t == null ? noTenantValue() : convert(t)
        }
        // o resolver da app pode consultar o banco (ex.: springSecurityService.currentUser): roda numa
        // sessão isolada, e a sessão aberta lá dentro (reentrância) não tem tenant
        if (RESOLVING.get()) return noTenantValue()
        RESOLVING.set(true)
        try {
            // resolvers da app podem devolver null em vez de lançar (ex.: sem usuário logado)
            Object t = Persistence.withIsolatedSession { -> resolve() }
            t ? t : noTenantValue()   // a verdade do Groovy: resolver que devolve "" ou 0 também conta como sem tenant
        } catch (TenantNotFoundException ignored) {
            noTenantValue()
        } finally {
            RESOLVING.remove()
        }
    }

    static boolean sessionMatches(Session session, Object tenant) {
        Object current = session.tenantIdentifierValue
        Object wanted = tenant.is(ROOT) ? rootValue() : tenant
        current == wanted
    }

    /** Chamado pelas APIs do GORM de classes multi-tenant. */
    static void requireTenant(Session session) {
        Object t = session.tenantIdentifierValue
        if (t == noTenantValue()) {
            // relança com a causa (o resolver explica por que não há tenant)
            if (!Tenants.CURRENT.bound && resolve() == null) throw new TenantNotFoundException('O tenant resolver não identificou o tenant (null)')
            throw new TenantNotFoundException('Nenhum tenant resolvido para a sessão atual')
        }
    }

    /**
     * {@code tenantId} primitivo (long/int) começa em 0, que conta como não preenchido: recebe o tenant da sessão,
     * como no GORM. Sem isso, o Hibernate compara o 0 com o tenant atual e recusa o INSERT. Não faz nada em
     * {@code withoutId} nem sem tenant na sessão.
     */
    static void fillPrimitive(DomainClass d, Object entity, Session session) {
        DomainProperty p = d.multiTenant ? d.tenantProperty : null
        if (p == null || !p.type.primitive) return
        Object value = p.get(entity)
        if (!(value instanceof Number) || ((Number) value).longValue() != 0L) return
        Object tenant = session.tenantIdentifierValue
        if (tenant == rootValue() || tenant == noTenantValue()) return
        p.set(entity, DataBinder.convert(tenant, p.type))
    }

    static boolean isRootSession(Session session) {
        session.tenantIdentifierValue == rootValue()
    }

    static class HibernateResolver implements CurrentTenantIdentifierResolver<Object> {
        // qualificado: numa classe aninhada estática, a chamada sem classe passa por
        // MissingMethodException antes de achar o método da classe externa
        @Override
        Object resolveCurrentTenantIdentifier() {
            TenantSupport.hibernateTenant()
        }

        @Override
        boolean validateExistingCurrentSessions() {
            false
        }

        @Override
        boolean isRoot(Object tenantId) {
            tenantId == TenantSupport.rootValue()
        }
    }
}
