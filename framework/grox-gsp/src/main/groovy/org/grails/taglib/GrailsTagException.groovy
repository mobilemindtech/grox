package org.grails.taglib

import groovy.transform.CompileStatic

/** Erro de uma tag ({@code throwTagError('...')} nas TagLibs), como no Grails. */
@CompileStatic
class GrailsTagException extends RuntimeException {

    GrailsTagException(String message) { super(message) }

    GrailsTagException(String message, Throwable cause) { super(message, cause) }
}
