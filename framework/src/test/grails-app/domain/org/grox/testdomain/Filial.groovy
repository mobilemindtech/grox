package org.grox.testdomain

/** Nomes escritos no mapping, com maiúsculas: são o nome físico exato (a tabela pode ter também a coluna em snake_case). */
class Filial {
    String nome
    String emailCco
    String foneFixo
    Filial matriz
    Integer ordem

    static mapping = {
        table 'filialAntiga'
        emailCco column: 'emailCco'
        matriz column: 'matrizId'
        ordem column: 'Order'   // palavra reservada: vai entre aspas
    }

    static constraints = {
        emailCco nullable: true
        foneFixo nullable: true
        matriz nullable: true
        ordem nullable: true
    }
}
