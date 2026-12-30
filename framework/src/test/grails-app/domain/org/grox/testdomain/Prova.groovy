package org.grox.testdomain

/** hasMany com ordenação no mapping: por propriedade (desc), por associação e em many-to-many. */
class Prova {
    String nome
    static hasMany = [questoes: Questao, revisoes: Questao, assuntos: Assunto]
    static mappedBy = [questoes: 'prova', revisoes: 'revisada']

    static mapping = {
        questoes sort: 'numero', order: 'desc'
        revisoes sort: 'assunto'
        assuntos sort: 'nome'
    }
}
