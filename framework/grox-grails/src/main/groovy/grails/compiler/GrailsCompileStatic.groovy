package grails.compiler

import groovy.transform.AnnotationCollector
import groovy.transform.CompileStatic

/**
 * {@code @GrailsCompileStatic} do Grails: compilação estática com as construções dinâmicas do framework liberadas
 * (dynamic finders, criteria, {@code addTo}/{@code removeFrom}, DSLs das domain classes, namespaces de TagLib).
 * O que é liberado está em {@link org.grox.compiler.GroxTypeCheckingExtension}; o resto é verificado na compilação.
 * Para deixar um método dinâmico: {@code @GrailsCompileStatic(TypeCheckingMode.SKIP)} ou {@code @CompileDynamic}.
 */
@AnnotationCollector
@CompileStatic(extensions = ['org.grox.compiler.GroxTypeCheckingExtension'])
@interface GrailsCompileStatic {
}
