package org.grox

import org.grox.data.validation.ValidationErrors
import org.grox.data.validation.Validator
import org.junit.jupiter.api.Test

/** Texto vazio só é conferido pelo {@code blank} e pelo {@code validator}, como no Grails. */
class TextoVazioTest {

    static class Boleto {
        String link = ''
        String email = ''
        String nome = ''
        String codigo = ''
    }

    @Test
    void 'texto vazio nao passa pelas outras constraints'() {
        def regras = [link  : [nullable: true, size: 1..100, minSize: 2], email: [nullable: true, email: true, inList: ['a']],
                      nome  : [blank: false], codigo: [nullable: true, matches: /\d+/, validator: { String v -> v != '' }]]
        def erros = new ValidationErrors('boleto')
        Validator.validate(new Boleto(), regras, erros)
        assert erros.allErrors*.field == ['nome', 'codigo']
        // um espaço não é vazio
        erros = new ValidationErrors('boleto')
        Validator.validate(new Boleto(link: ' ', nome: 'x', codigo: '1'), regras, erros)
        assert erros.allErrors*.field == ['link']
    }
}
