package org.grox.data.tenant

import org.grox.data.DomainClass
import org.hibernate.Hibernate
import org.hibernate.Session
import org.hibernate.StaleObjectStateException
import org.hibernate.binder.internal.TenantIdBinder
import org.hibernate.boot.Metadata
import org.hibernate.engine.spi.FilterDefinition
import org.hibernate.engine.spi.SessionFactoryImplementor
import org.hibernate.event.service.spi.EventListenerRegistry
import org.hibernate.event.spi.EventType
import org.hibernate.event.spi.MergeContext
import org.hibernate.event.spi.MergeEvent
import org.hibernate.event.spi.MergeEventListener

/**
 * Tenant nas associações, como no GORM: o filtro vale para consultas, {@code get} e coleções, mas seguir um para-um
 * ({@code empresa.endereco}, lazy, join ou {@code where e.endereco.rua}) chega ao registro mesmo que ele seja de
 * outro tenant ou não haja tenant na sessão.
 *
 * <p>O {@code @TenantId} do Hibernate filtra também a carga por chave. {@link #relax} desliga só essa parte, e o Grox
 * passa a verificar o tenant onde a chave vem de fora: {@code get}/{@code load} ({@link #visible}) e o merge de uma
 * instância destacada, que sem isso sobrescreveria o registro de outro tenant.
 */
@groovy.transform.CompileStatic
class TenantAssociations implements MergeEventListener {

    private final Map<Class, DomainClass> byType

    private TenantAssociations(Map<Class, DomainClass> byType) {
        this.byType = byType
    }

    /** Troca a definição do filtro de tenant antes de criar o {@code SessionFactory}. */
    static void relax(Metadata metadata) {
        FilterDefinition f = metadata.filterDefinitions.get(TenantIdBinder.FILTER_NAME)
        if (f == null) return
        String p = TenantIdBinder.PARAMETER_NAME
        metadata.filterDefinitions.put(f.filterName, new FilterDefinition(f.filterName, f.defaultFilterCondition,
                f.autoEnabled, false, Collections.singletonMap(p, f.getParameterJdbcMapping(p)), [:]))
    }

    static void register(org.hibernate.SessionFactory sf, Collection<DomainClass> domains) {
        Map<Class, DomainClass> byType = [:]
        for (DomainClass d : domains) if (d.multiTenant) byType.put(d.type, d)
        if (byType.isEmpty()) return
        ((SessionFactoryImplementor) sf).serviceRegistry.requireService(EventListenerRegistry)
                .prependListeners(EventType.MERGE, (MergeEventListener) new TenantAssociations(byType))
    }

    /** O registro é do tenant da sessão (ou a sessão vê todos, em {@code withoutId}). */
    static boolean visible(DomainClass d, Object entity, Session session) {
        if (!d.multiTenant || TenantSupport.isRootSession(session)) return true
        TenantSupport.convert(d.tenantProperty.get(Hibernate.unproxy(entity))) == session.tenantIdentifierValue
    }

    @Override
    void onMerge(MergeEvent event) {
        check(event)
    }

    @Override
    void onMerge(MergeEvent event, MergeContext copiedAlready) {
        check(event)
    }

    private void check(MergeEvent event) {
        Object entity = event.original
        if (entity == null) return
        DomainClass d = byType.get(Hibernate.getClass(entity))
        Session s = event.session
        if (d == null || TenantSupport.isRootSession(s) || s.contains(entity)) return
        Object instance = Hibernate.unproxy(entity)
        Object id = d.composite ? instance : d.identity.get(instance)
        if (id == null) return
        // o merge usa a instância já carregada: não há consulta a mais
        Object stored = s.find(d.type, id)
        if (stored != null && !visible(d, stored, s)) throw new StaleObjectStateException(d.type.name, id)
    }
}
