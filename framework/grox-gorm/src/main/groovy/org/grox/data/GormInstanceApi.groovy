package org.grox.data

import grails.validation.ValidationException
import org.grox.core.ClassUtils
import org.grox.data.tenant.TenantSupport
import org.grails.datastore.mapping.engine.event.PostDeleteEvent
import org.grails.datastore.mapping.engine.event.PostInsertEvent
import org.grails.datastore.mapping.engine.event.PostUpdateEvent
import org.grails.datastore.mapping.engine.event.PreDeleteEvent
import org.grails.datastore.mapping.engine.event.PreInsertEvent
import org.grails.datastore.mapping.engine.event.PreUpdateEvent
import org.grails.datastore.mapping.multitenancy.exceptions.TenantNotFoundException
import org.hibernate.Session
import org.hibernate.engine.spi.EntityEntry
import org.hibernate.engine.spi.SessionImplementor
import org.springframework.dao.DataIntegrityViolationException

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime

/** Métodos de instância do GORM ({@code save}, {@code delete}, {@code addTo*}...). */
class GormInstanceApi {

    static Object save(Object entity, Map opts) {
        DomainClass d = Gorm.domain(entity.getClass())
        Boolean isNew = d.composite ? null : d.identity.get(entity) == null
        Persistence.withTransaction {
            Session s = Persistence.currentSession()
            if (d.multiTenant) {
                TenantSupport.requireTenant(s)
                TenantSupport.fillPrimitive(d, entity, s)
                Object tv = d.tenantProperty.get(entity)
                boolean unset = tv == null || (d.tenantProperty.type.primitive && tv instanceof Number && ((Number) tv).longValue() == 0L)
                if (TenantSupport.isRootSession(s) && unset) {
                    throw new TenantNotFoundException("${d.name}: dentro de withoutId o ${d.tenantProperty.name} deve ser informado")
                }
            }
            boolean managed = s.contains(entity)
            // save() da própria entidade num evento do INSERT (afterInsert com id IDENTITY): o Hibernate ainda a está
            // gravando e não responde se é somente leitura; o que mudar vai no próximo flush
            boolean saving = managed && inserting(s, entity)
            if (d.composite && isNew == null) {
                // chave composta: nova se não está na sessão e não existe no banco (ou save(insert: true))
                isNew = !managed && (opts?.insert == true || s.find(d.type, entity) == null)
            }
            // save() sem alteração não é update: o beforeUpdate e o lastUpdated sujariam a entidade, com um UPDATE (e a
            // versão) a mais. O que mudar depois, o flush vê (DomainEventBridge)
            // lida com read(), ou com uma validação que falhou antes: volta a ser modificável, e como no GORM o save() conta
            // como alteração se ela tiver versão
            boolean wasReadOnly = managed && !isNew && !saving && s.isReadOnly(entity)
            if (wasReadOnly) writable(s, entity)
            boolean unchanged = managed && !isNew && !saving && !(wasReadOnly && d.version) && !changed(s, entity)
            if (!unchanged) {
                event(entity, isNew ? 'beforeInsert' : 'beforeUpdate')
                if (!GormEvents.fire(isNew ? new PreInsertEvent(entity) : new PreUpdateEvent(entity))) return null
                timestamps(d, entity, isNew)
            }
            if (opts?.validate != false && !entity.validate()) {
                // como o GORM: a entidade inválida não pode ser gravada pelo flush/commit
                if (managed && !saving) s.setReadOnly(entity, true)
                if (opts?.failOnError) throw new ValidationException("Validação falhou para ${d.name}", entity.errors)
                return null
            }
            Object stored = entity
            // os eventos before* já rodaram: o flush não os dispara de novo (DomainEventBridge)
            if (!unchanged) DomainEventBridge.handled(s, entity)
            if (!managed) {
                try {
                    if (isNew) {
                        s.persist(entity)   // com id IDENTITY, o INSERT já sai aqui
                    } else {
                        Object merged = DetachedCopies.merge(s, d, entity)
                        DomainEventBridge.handled(s, merged)
                        stored = merged
                        if (!d.composite) d.identity.set(entity, d.identity.get(merged))
                        if (d.version) d.version.set(entity, d.version.get(merged))
                    }
                } catch (RuntimeException e) {
                    throw Persistence.translate(e)
                }
            }
            if (d.tenantHasOne) HasOneCascade.afterSave(s, d, entity, stored)
            if (opts?.flush) {
                flush(s)
                DetachedCopies.flushed(s)
            }
            GormEvents.fire(isNew ? new PostInsertEvent(entity) : new PostUpdateEvent(entity))
            entity
        }
    }

    /**
     * Tira a entidade do modo somente leitura. O Hibernate não guarda os valores originais de uma entidade assim, e ao
     * voltar toma os atuais como originais: não veria o que já mudou. Os originais vêm do banco.
     */
    private static void writable(Session s, Object entity) {
        s.setReadOnly(entity, false)
        EntityEntry e = entry(entity)
        SessionImplementor si = s.unwrap(SessionImplementor)
        Object[] stored = e?.loadedState == null ? null : e.persister.getDatabaseSnapshot(e.id, si)
        if (stored == null) return
        Object[] values = e.persister.getValues(entity)
        int[] modified = e.persister.findModified(stored, values, entity, si)
        for (int i : modified) {
            def type = e.persister.propertyTypes[i]
            Object old = stored[i]
            if (type instanceof org.hibernate.type.EntityType) {
                // no snapshot do banco, a associação é só o id
                old = old == null || Gorm.isDomain(old.getClass()) ? old : s.getReference(((org.hibernate.type.EntityType) type).associatedEntityName, old)
            } else if (!(type instanceof org.hibernate.type.BasicType) && values[i] != null) {
                old = null
            }
            e.loadedState[i] = old
        }
    }

    /** Se alguma coluna mudou desde a carga, pela comparação do próprio Hibernate ({@code 1.0} e {@code 1.00} são iguais). */
    private static boolean changed(Session s, Object entity) {
        EntityEntry e = entry(entity)
        if (e?.loadedState == null) return true
        try {
            int[] dirty = e.persister.findDirty(e.persister.getValues(entity), e.loadedState, entity, s.unwrap(SessionImplementor))
            return (dirty != null && dirty.length > 0) || (e.persister.versioned && collectionChanged(e, entity))
        } catch (org.hibernate.TransientObjectException ignored) {
            return true   // associada a uma entidade ainda não gravada
        }
    }

    /** Item a mais ou a menos numa coleção: para o Hibernate, altera o dono só se ele tiver versão. */
    private static boolean collectionChanged(EntityEntry e, Object entity) {
        Object[] values = e.persister.getValues(entity)
        org.hibernate.type.Type[] types = e.persister.propertyTypes
        for (int i = 0; i < types.length; i++) {
            if (!types[i].collectionType || values[i] == null) continue
            if (values[i] instanceof org.hibernate.collection.spi.PersistentCollection) {
                def c = (org.hibernate.collection.spi.PersistentCollection) values[i]
                if (c.dirty || c.hasQueuedOperations()) return true
            } else if (values[i] instanceof Collection && !((Collection) values[i]).isEmpty()) return true
        }
        false
    }

    /** O INSERT da entidade está em andamento nesta sessão. */
    private static boolean inserting(Session s, Object entity) {
        def entry = ((org.hibernate.engine.spi.SessionImplementor) s).persistenceContextInternal.getEntry(entity)
        entry != null && entry.status == org.hibernate.engine.spi.Status.SAVING
    }

    /** Como o GORM/Spring: violação de restrição no banco vira {@link DataIntegrityViolationException}. */
    static void flush(Session s) {
        try {
            s.flush()
        } catch (RuntimeException e) {
            throw Persistence.translate(e)
        }
    }

    static void delete(Object entity, Map opts) {
        Persistence.withTransaction {
            Session s = Persistence.currentSession()
            DomainClass d = Gorm.domain(entity.getClass())
            if (d.multiTenant) TenantSupport.requireTenant(s)
            // já apagada nesta sessão: tirar o filho da coleção e salvar o dono apaga o filho (orphan-removal), e o
            // delete() que as apps fazem em seguida (preciso no Grails) não tem mais linha
            if (!d.composite && !s.contains(entity) && DomainEventBridge.deleted(s, d.type, d.identity.get(entity))) return
            event(entity, 'beforeDelete')
            if (!GormEvents.fire(new PreDeleteEvent(entity))) return
            try {
                s.remove(s.contains(entity) ? entity : s.merge(entity))
            } catch (RuntimeException e) {
                throw Persistence.translate(e)
            }
            if (opts?.flush) flush(s)
            GormEvents.fire(new PostDeleteEvent(entity))
        }
    }

    /** {@code merge()}: copia o estado para a instância gerenciada e a devolve. */
    static Object merge(Object entity, Map opts) {
        Persistence.withTransaction {
            Session s = Persistence.currentSession()
            Object merged = s.merge(entity)
            if (opts?.flush) flush(s)
            merged
        }
    }

    /** {@code attach()}: reassocia uma instância destacada à sessão corrente. */
    static Object attach(Object entity) {
        Persistence.withSession { Session s ->
            if (!s.contains(entity)) {
                DomainClass dc = Gorm.domain(entity.getClass())
                Object managed = DetachedCopies.merge(s, dc, entity)
                if (!dc.composite) dc.identity.set(entity, dc.identity.get(managed))
            }
        }
        entity
    }

    private static EntityEntry entry(Object entity) {
        Session s = Persistence.currentHolder()?.session
        if (s == null || !s.contains(entity)) return null
        s.unwrap(SessionImplementor).persistenceContextInternal.getEntry(entity)
    }

    /** Valor carregado do banco (antes das alterações em memória), ou null se não gerenciada. */
    static Object getPersistentValue(Object entity, String property) {
        EntityEntry e = entry(entity)
        if (e?.loadedState == null) return null
        int i = e.persister.propertyNames.toList().indexOf(property)
        i < 0 ? null : e.loadedState[i]
    }

    static List<String> getDirtyPropertyNames(Object entity) {
        EntityEntry e = entry(entity)
        if (e?.loadedState == null) return []
        String[] names = e.persister.propertyNames
        List<String> dirty = []
        for (int i = 0; i < names.length; i++) {
            Object current = entity[names[i]]
            if (!Objects.equals(current, e.loadedState[i])) dirty << names[i]
        }
        dirty
    }

    /** Instância nova ou destacada conta como alterada (não há como comparar). */
    static boolean isDirty(Object entity, String property = null) {
        EntityEntry e = entry(entity)
        if (e?.loadedState == null) return true
        property == null ? !getDirtyPropertyNames(entity).isEmpty() : property in getDirtyPropertyNames(entity)
    }

    static Object refresh(Object entity) {
        Persistence.withSession { Session s -> s.refresh(entity) }
        entity
    }

    static Object discard(Object entity) {
        Persistence.withSession { Session s -> s.detach(entity) }
        entity
    }

    static boolean isAttached(Object entity) {
        Persistence.currentHolder()?.session?.contains(entity) ?: false
    }

    /** Id da associação para-um {@code <nome>Id}; de um proxy lazy, sem ir ao banco. */
    static Object associationId(Object entity, String property) {
        DomainProperty p = property.length() > 2 && property.endsWith('Id') ?
                Gorm.domain(entity.getClass())[property.substring(0, property.length() - 2)] : null
        if (p?.referencedType == null || p.collection) throw new MissingPropertyException(property, entity.getClass())
        Object other = p.get(entity)
        if (other == null) return null
        def lazy = org.hibernate.proxy.HibernateProxy.extractLazyInitializer(other)
        lazy != null ? lazy.identifier : Gorm.domain(p.referencedType).identity.get(other)
    }

    /** {@code addToLivros(livro)} / {@code removeFromLivros(livro)} (também aceita Map). */
    static Object relation(Object entity, String method, Object[] args) {
        boolean add = method.startsWith('addTo')
        if (!(add || method.startsWith('removeFrom')) || args.length != 1) {
            throw new MissingMethodException(method, entity.getClass(), args)
        }
        DomainClass d = Gorm.domain(entity.getClass())
        String prop = method.substring(add ? 5 : 10).uncapitalize()
        DomainProperty p = d[prop]
        if (!p?.collection) throw new MissingMethodException(method, entity.getClass(), args)
        Object item = args[0] instanceof Map ? p.referencedType.newInstance((Map) args[0]) : args[0]
        Collection coll = (Collection) p.get(entity)
        if (coll == null) {
            coll = List.isAssignableFrom(p.type) ? new ArrayList() : new LinkedHashSet()
            p.set(entity, coll)
        }
        if (p.kind == DomainProperty.Kind.MANY_TO_MANY) {
            // mantém os dois lados em memória (como o GORM)
            DomainProperty other = Gorm.domain(item.getClass()).persistentProperties.values()
                    .find { it.kind == DomainProperty.Kind.MANY_TO_MANY && (it.mappedBy == p.name || p.mappedBy == it.name) }
            Collection back = other ? (Collection) other.get(item) : null
            if (other && back == null && add) {
                back = new LinkedHashSet()
                other.set(item, back)
            }
            if (add) {
                coll.add(item)
                back?.add(entity)
            } else {
                coll.remove(item)
                back?.remove(entity)
            }
            return entity
        }
        if (add) {
            coll.add(item)
            if (p.mappedBy) item[p.mappedBy] = entity
        } else {
            coll.remove(item)
            if (p.mappedBy && item[p.mappedBy].is(entity)) item[p.mappedBy] = null
        }
        entity
    }

    static void timestamps(DomainClass d, Object entity, boolean isNew) {
        if (!d.autoTimestamp) return
        DomainProperty created = d['dateCreated']
        DomainProperty updated = d['lastUpdated']
        if (isNew && created && created.get(entity) == null) created.set(entity, now(created.type))
        if (updated) updated.set(entity, now(updated.type))
    }

    private static Object now(Class t) {
        // comparar classes com ==: 'case Date' testaria instância
        if (t == Date) return new Date()
        if (t == Instant) return Instant.now()
        if (t == LocalDateTime) return LocalDateTime.now()
        if (t == LocalDate) return LocalDate.now()
        if (t == OffsetDateTime) return OffsetDateTime.now()
        if (t == Long || t == long) return System.currentTimeMillis()
        null
    }

    private static void event(Object entity, String name) {
        if (entity.respondsTo(name)) entity.invokeMethod(name, null)
    }

    /**
     * O mesmo mapa do {@code getProperties} do Groovy, sem a própria {@code properties}: por causa do
     * {@code setProperties} do binding, ela entra na lista e o do Groovy chamaria a si mesmo até estourar a pilha.
     * Como nele, a propriedade cujo getter falha fica de fora.
     */
    static Map<String, Object> properties(Object entity) {
        Map<String, Object> values = [:]
        for (MetaProperty mp : entity.metaClass.properties) {
            if (mp.name == 'properties' || mp.name.startsWith('org_grox_')) continue
            if (mp instanceof MetaBeanProperty && ((MetaBeanProperty) mp).getter == null && ((MetaBeanProperty) mp).field == null) continue
            try {
                values[mp.name] = mp.getProperty(entity)
            } catch (Exception ignored) {
            }
        }
        values
    }

    static String toString(Object entity) {
        DomainClass d = Gorm.domain(entity.getClass())
        String id = d.composite ? d.compositeProperties.collect { p -> def v = p.get(entity); p.association && v != null ? Gorm.domain(v.getClass()).identity?.get(v) : v }.join(', ') : String.valueOf(d.identity.get(entity))
        "${ClassUtils.userClass(entity.getClass()).name} : ${id}"
    }
}
