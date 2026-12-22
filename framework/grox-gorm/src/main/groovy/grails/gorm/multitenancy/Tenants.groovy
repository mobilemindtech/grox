package grails.gorm.multitenancy

import org.grox.data.Persistence
import org.grox.data.tenant.TenantSupport
import org.grails.datastore.mapping.multitenancy.exceptions.TenantNotFoundException

/**
 * API de tenants do GORM: {@code Tenants.currentId()}, {@code Tenants.withId(id) { }},
 * {@code Tenants.withCurrent { }}, {@code Tenants.withoutId { }}. Cada uma também com o datastore (a instância,
 * como o {@code hibernateDatastore} injetado, ou a classe) no primeiro argumento, como no GORM: o Grox tem um
 * datastore só, então o argumento é aceito e ignorado.
 */
class Tenants {

    /** Tenant forçado por withId/withoutId (tem precedência sobre o resolver). */
    static final ScopedValue<Object> CURRENT = ScopedValue.newInstance()

    static Serializable currentId() {
        if (CURRENT.bound) {
            Object v = CURRENT.get()
            if (v.is(TenantSupport.ROOT)) throw new TenantNotFoundException('Nenhum tenant: bloco withoutId')
            return (Serializable) v
        }
        TenantSupport.resolve()
    }

    static Serializable currentIdOrNull() {
        try {
            currentId()
        } catch (TenantNotFoundException ignored) {
            null
        }
    }

    static <T> T withId(Serializable tenantId, Closure<T> body) {
        if (tenantId == null) throw new TenantNotFoundException('withId com tenant nulo')
        run(TenantSupport.convert(tenantId), body)
    }

    static <T> T withCurrent(Closure<T> body) {
        withId(currentId(), body)
    }

    /** Sem filtro de tenant (vê os dados de todos). */
    static <T> T withoutId(Closure<T> body) {
        run(TenantSupport.ROOT, body)
    }

    static Serializable currentId(Object datastore) {
        currentId()
    }

    static <T> T withId(Object datastore, Serializable tenantId, Closure<T> body) {
        withId(tenantId, body)
    }

    static <T> T withCurrent(Object datastore, Closure<T> body) {
        withCurrent(body)
    }

    static <T> T withoutId(Object datastore, Closure<T> body) {
        withoutId(body)
    }

    private static <T> T run(Object tenant, Closure<T> body) {
        def holder = Persistence.currentHolder()
        boolean dados = holder != null && Persistence.available
        // a sessão Hibernate fixa o tenant na abertura: a da requisição abre aqui, antes do bloco, com o tenant
        // normal dela (abrir dentro do bloco a prenderia ao tenant forçado). Com o mesmo tenant, o bloco a usa, e as
        // entidades continuam ligadas a ela (lazy na view, dirty checking); com outro, usa uma sessão própria, que
        // numa requisição fica aberta até o fim dela (lazy na view, como no Grails)
        if (dados) holder.session
        org.grox.core.Scoped.where(CURRENT, tenant, { ->
            if (dados && !TenantSupport.sessionMatches(holder.session, tenant)) {
                return Persistence.withTenantSession(tenant) { invokeBody(body, tenant) }
            }
            invokeBody(body, tenant)
        })
    }

    // não chamar de "call": dentro de closure resolveria para Closure.call
    private static <T> T invokeBody(Closure<T> body, Object tenant) {
        body.maximumNumberOfParameters == 0 ? body.call() : body.call(tenant.is(TenantSupport.ROOT) ? null : tenant)
    }
}
