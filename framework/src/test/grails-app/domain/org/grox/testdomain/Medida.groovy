package org.grox.testdomain

/** Getters escritos na classe: o valor gravado é o deles, como no GORM. */
class Medida {
    String nome
    String rotulo
    Double medida1
    Double medida2
    Double valor
    Boolean ativa

    String getRotulo() { rotulo ?: "Medida ${nome}".toString() }

    Double getValor() { [medida1, medida2].findAll { it != null }.with { it ? (Double) (it.sum() / it.size()) : null } }

    static constraints = {
        medida1 nullable: true
        medida2 nullable: true
        valor nullable: true
        ativa nullable: true
    }
}
