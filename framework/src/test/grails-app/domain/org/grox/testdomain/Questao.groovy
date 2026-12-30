package org.grox.testdomain

class Questao {
    Integer numero
    Assunto assunto
    Prova revisada
    static belongsTo = [prova: Prova]

    static constraints = {
        assunto nullable: true
        revisada nullable: true
    }
}
