package org.grox.testdomain

import grails.gorm.MultiTenant

/** Pai multi-tenant com tenantId primitivo (teste do tenant dos filhos gravados por cascata). */
class Fatura implements MultiTenant<Fatura> {
    long tenantId
    String descricao

    static hasMany = [itens: FaturaItem]
}
