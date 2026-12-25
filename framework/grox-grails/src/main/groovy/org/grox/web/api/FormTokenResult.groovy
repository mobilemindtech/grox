package org.grox.web.api

/** Retorno do {@code withForm}: {@code withForm { ... }.invalidToken { ... }}. */
class FormTokenResult {

    final boolean valid
    /** O que o closure do {@code withForm} devolveu. */
    final Object value

    FormTokenResult(boolean valid, Object value) {
        this.valid = valid
        this.value = value
    }

    /** Executado se o token faltar, não conferir ou já tiver sido usado. */
    Object invalidToken(Closure body) {
        valid ? value : body.call()
    }
}
