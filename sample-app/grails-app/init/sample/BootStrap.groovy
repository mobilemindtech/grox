package sample

import grails.boot.StartupTask
import grails.gorm.multitenancy.Tenants
import sample.auth.Role
import sample.auth.User
import sample.auth.UserRole

class BootStrap {

    def grailsApplication

    def init = { servletContext ->
        // segurança (todos os ambientes; as senhas são codificadas no beforeInsert). A tarefa aparece na página de
        // progresso da subida (grails.startup.progress.*): "Usuários de exemplo: 2 de 4, agora em joao"
        def admin = new Role(authority: 'ROLE_ADMIN').save(failOnError: true)
        def user = new Role(authority: 'ROLE_USER').save(failOnError: true)
        def usuarios = [[username: 'admin', tenantId: 'acme', role: admin], [username: 'maria', tenantId: 'acme', role: user],
                        [username: 'joao', tenantId: 'globex', role: user], [username: 'inativo', tenantId: 'acme', role: user, enabled: false]]
        StartupTask.start(grailsApplication?.mainContext, 'Usuários de exemplo', usuarios.size()).withCloseable { task ->
            usuarios.each { Map u ->
                task.startItem(u.username)
                UserRole.create(new User(username: u.username, password: u.username, tenantId: u.tenantId,
                        enabled: u.enabled != false).save(failOnError: true), u.role)
            }
        }
        // só para o teste da página de progresso (ProgressoSubidaTest): segura o BootStrap até ser liberado
        Long pausa = Long.getLong('sample.bootstrap.pausaMs')
        if (pausa) StartupTask.start(grailsApplication?.mainContext, 'Pausa do teste', -1).withCloseable { Thread.sleep(pausa) }
        Tenants.withId('acme') { new Tarefa(titulo: 'Revisar contrato').save(failOnError: true) }
        Tenants.withId('globex') { new Tarefa(titulo: 'Planejar sprint').save(failOnError: true) }

        environments {
            development {
                def dev = new Grupo(nome: 'Desenvolvimento').save(failOnError: true)
                new Grupo(nome: 'Operações').save(failOnError: true)
                new Usuario(nome: 'Ana', email: 'ana@exemplo.com', idade: 30, grupo: dev).save(failOnError: true)
                new Usuario(nome: 'Bruno', email: 'bruno@exemplo.com', idade: 17).save(failOnError: true)
            }
        }
    }

    def destroy = {
    }
}
