package grails.gorm.multitenancy

/**
 * Compatibilidade com o {@code CurrentTenantHolder} do GORM: {@code withoutTenant} é o {@link Tenants#withoutId}, que
 * no Grox não abre sessão (só marca o escopo); a sessão aberta depois, dentro do bloco, vê todos os tenants.
 */
class CurrentTenantHolder {

    static <T> T withoutTenant(Closure<T> body) { Tenants.withoutId(body) }

    static <T> T withoutTenant(Object datastore, Closure<T> body) { Tenants.withoutId(body) }

    static <T> T withTenant(Serializable tenantId, Closure<T> body) { Tenants.withId(tenantId, body) }

    static <T> T withTenant(Object datastore, Serializable tenantId, Closure<T> body) { Tenants.withId(tenantId, body) }

    static Serializable get() { Tenants.currentIdOrNull() }
}
