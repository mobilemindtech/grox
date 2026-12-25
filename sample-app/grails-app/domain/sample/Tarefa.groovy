package sample

import grails.compiler.GrailsCompileStatic
import grails.gorm.MultiTenant

/** Multi-tenant (DISCRIMINATOR): cada empresa só vê as próprias tarefas. */
@GrailsCompileStatic
class Tarefa implements MultiTenant<Tarefa> {
    String titulo
    boolean concluida
    Date dateCreated
    String tenantId
    /** Opcional; muitos-para-um (proxy lazy), para o teste de lazy na view com Tenants.withId. */
    Grupo grupo

    static constraints = {
        titulo blank: false, size: 1..200
        grupo nullable: true
    }

    static mapping = {
        sort 'titulo'
    }
}
