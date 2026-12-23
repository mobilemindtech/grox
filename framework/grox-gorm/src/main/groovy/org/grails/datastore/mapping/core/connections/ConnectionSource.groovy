package org.grails.datastore.mapping.core.connections

/** Compatibilidade com o {@code ConnectionSource} do GORM: só os nomes da conexão padrão. */
interface ConnectionSource {
    String DEFAULT = 'DEFAULT'
    String OLD_DEFAULT = 'default'
}
