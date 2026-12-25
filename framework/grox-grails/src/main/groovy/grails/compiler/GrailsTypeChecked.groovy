package grails.compiler

import groovy.transform.AnnotationCollector
import groovy.transform.TypeChecked

/** {@code @GrailsTypeChecked} do Grails: a verificação de {@link GrailsCompileStatic}, com o bytecode dinâmico. */
@AnnotationCollector
@TypeChecked(extensions = ['org.grox.compiler.GroxTypeCheckingExtension'])
@interface GrailsTypeChecked {
}
