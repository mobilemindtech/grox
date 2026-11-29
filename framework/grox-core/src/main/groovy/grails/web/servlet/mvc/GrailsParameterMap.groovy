package grails.web.servlet.mvc

/**
 * Compatibilidade com o {@code GrailsParameterMap}: tipo dos {@code params} (o {@code GroxParams} o
 * estende), para assinaturas como {@code def salvar(GrailsParameterMap params)} em services.
 * <p>{@code @POJO}, como o {@link org.grox.http.GroxParams}: sem o custo do {@code setProperty} dinâmico do Groovy 6.
 */
@groovy.transform.CompileStatic
@groovy.transform.stc.POJO
class GrailsParameterMap extends LinkedHashMap<String, Object> {
}
