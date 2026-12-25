package org.springframework.validation

/** Compatibilidade com o {@code ObjectError} do Spring: erro de validação de um objeto. */
class ObjectError implements org.grox.i18n.MessageResolvable {
    String objectName
    /** Códigos de mensagem, do mais específico ao mais genérico. */
    List<String> codes = []
    Object[] arguments = new Object[0]
    String defaultMessage

    /**
     * A mensagem padrão; sem uma própria, o texto do código mais genérico no locale da requisição, com os marcadores
     * ({@code {0}}), como no Grails: as apps o formatam com {@code MessageFormat} e os {@link #arguments}.
     */
    String getDefaultMessage() {
        if (defaultMessage != null || !codes) return defaultMessage
        org.grox.data.json.GormJson.messages?.find(codes.last(), org.grox.http.CurrentRequest.orNull()?.locale)
    }

    String getCode() {
        codes ? codes.last() : null
    }
}
