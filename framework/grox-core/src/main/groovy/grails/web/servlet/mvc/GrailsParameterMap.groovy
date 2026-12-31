package grails.web.servlet.mvc

/**
 * Compatibilidade com o {@code GrailsParameterMap}: tipo dos {@code params} (o {@code GroxParams} o
 * estende), para assinaturas como {@code def salvar(GrailsParameterMap params)} em services.
 * <p>{@code @POJO}, como o {@link org.grox.http.GroxParams}: sem o custo do {@code setProperty} dinâmico do Groovy 6.
 */
@groovy.transform.CompileStatic
@groovy.transform.stc.POJO
class GrailsParameterMap extends LinkedHashMap<String, Object> {

    // params["itens[${i}].id"] = x: a chave GString vira String, como no Grails (senão ninguém mais a encontra)

    void putAt(Object key, Object value) { put(String.valueOf(key), value) }

    Object getAt(Object key) { get(key) }

    @Override
    boolean containsKey(Object key) { super.containsKey(key instanceof GString ? key.toString() : key) }

    @Override
    Object remove(Object key) { super.remove(key instanceof GString ? key.toString() : key) }
}
