package org.springframework.context.support

import org.springframework.context.MessageSource

/** Compatibilidade com o {@code MessageSourceAccessor} do Spring. Sem {@code MessageSource}, vale a mensagem padrão. */
class MessageSourceAccessor {

    private final MessageSource source
    private final Locale locale

    MessageSourceAccessor(MessageSource source, Locale locale = null) {
        this.source = source
        this.locale = locale
    }

    String getMessage(String code, String defaultMessage) { getMessage(code, null, defaultMessage, null) }

    String getMessage(String code, String defaultMessage, Locale locale) { getMessage(code, null, defaultMessage, locale) }

    String getMessage(String code, Object[] args, String defaultMessage) { getMessage(code, args, defaultMessage, null) }

    String getMessage(String code, Object[] args, String defaultMessage, Locale locale) {
        source == null ? defaultMessage : source.getMessage(code, args, defaultMessage, locale ?: this.locale ?: Locale.default)
    }
}
