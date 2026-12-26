package org.grox

import org.grox.http.FlashScope
import org.junit.jupiter.api.Test

class FlashScopeTest {

    @Test
    void 'remove tira o valor desta requisicao e da proxima'() {
        def flash = new FlashScope()
        flash.message = 'antiga'
        flash.advance()
        flash.message = 'nova'
        flash.error = 'fica'
        assert flash.remove('message') == 'nova'
        assert flash.message == null && !flash.containsKey('message')
        flash.advance()
        assert flash.message == null && flash.error == 'fica'
        // o que veio da requisição anterior também sai
        assert flash.remove('error') == 'fica' && flash.isEmpty()
    }

    @Test
    void 'remove e clear so marcam mudanca quando havia valor'() {
        def flash = new FlashScope()
        assert flash.remove('nada') == null
        flash.clear()
        assert !flash.modified          // não regrava a sessão
        flash.message = 'x'
        flash.clear()
        assert flash.isEmpty() && flash.modified
    }
}
