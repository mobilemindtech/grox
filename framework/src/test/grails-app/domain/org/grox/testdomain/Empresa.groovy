package org.grox.testdomain

/** Classe comum (sem tenant) que aponta para uma multi-tenant, como o cadastro do próprio tenant. */
class Empresa {
    String nome
    Nota nota

    static constraints = {
        nota nullable: true
    }
}
