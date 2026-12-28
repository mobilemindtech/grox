package org.grox.testdomain

/** Registra os eventos de domain (teste do DomainEventBridge). */
class Evento {
    String nome
    String marca
    Date dateCreated
    Date lastUpdated

    static List<String> chamadas = Collections.synchronizedList([])

    /** Código extra a rodar nos eventos {@code after*}, por nome do evento (recebe a entidade). */
    static Map<String, Closure> extra = [:]

    static constraints = {
        marca nullable: true
    }

    def beforeValidate() { chamadas << 'beforeValidate' }

    def beforeInsert() { chamadas << 'beforeInsert' }

    def beforeUpdate() {
        chamadas << 'beforeUpdate'
        marca = 'alterado em beforeUpdate'   // alteração feita no evento: precisa ir para o SQL
    }

    def afterInsert() {
        chamadas << 'afterInsert'
        extra.afterInsert?.call(this)
    }

    def afterUpdate() {
        chamadas << 'afterUpdate'
        extra.afterUpdate?.call(this)
    }

    def afterDelete() {
        chamadas << 'afterDelete'
        extra.afterDelete?.call(this)
    }

    def afterLoad() { chamadas << 'afterLoad' }
}
