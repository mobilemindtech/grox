package org.grox.testdomain

import grails.gorm.MultiTenant

/** Filho multi-tenant com tenantId primitivo, que começa em 0. */
class FaturaItem implements MultiTenant<FaturaItem> {
    long tenantId
    String nome
    Long tenantNoEvento

    static belongsTo = [fatura: Fatura]

    static constraints = {
        tenantNoEvento nullable: true
    }

    def beforeInsert() { tenantNoEvento = tenantId }
}
