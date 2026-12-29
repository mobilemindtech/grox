package org.grox.service

import groovy.concurrent.Actor
import groovy.concurrent.Awaitable
import org.codehaus.groovy.runtime.InvokerHelper
import org.grox.core.ContextPropagation

import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.ExecutionException

/**
 * Proxy-subclasse de um service (injeção tipada continua funcionando) que aplica:
 * <ul>
 *   <li>{@code static actor = true}: cada chamada vira mensagem para um ator; quem chama
 *       bloqueia (em virtual thread) e o contexto ({@link ContextPropagation}) é propagado;</li>
 *   <li>os {@link ServiceInterceptor} dos módulos (transação e tenant do GORM), do primeiro (por fora)
 *       ao último.</li>
 * </ul>
 * Chamadas internas ({@code this.metodo()}) não passam pelo proxy. A subclasse é gerada pelo
 * {@link ServiceProxyClass}; sem ela, o {@code ProxyGenerator} do Groovy.
 * <p>{@code @CompileStatic}: roda em toda chamada de service, e o mesmo call site atende services de tipos
 * diferentes (no despacho dinâmico, o Groovy religava o call site a cada troca de tipo).
 */
@groovy.transform.CompileStatic
class ServiceProxies {

    static final Set<String> SKIP = ['getMetaClass', 'setMetaClass', 'invokeMethod', 'getProperty', 'setProperty',
                                     'equals', 'hashCode', 'toString', 'getClass', 'getLog'] as Set

    /**
     * @param arounds por nome de método, os interceptadores na ordem (o primeiro por fora)
     * @param actors recebe o ator do service, com {@code actor}
     */
    static Object create(Class<?> type, Object target, boolean actor, Map<String, List<ServiceAdvice>> arounds, List<Actor> actors) {
        List<Method> methods = proxiedMethodList(type)
        int n = methods.size()
        String[] names = new String[n]
        ServiceAdvice[][] advices = new ServiceAdvice[n][]
        boolean[] direct = new boolean[n]
        for (int i = 0; i < n; i++) {
            names[i] = methods.get(i).name
            List<ServiceAdvice> chain = arounds.get(names[i])
            advices[i] = chain == null ? new ServiceAdvice[0] : chain.toArray(new ServiceAdvice[0])
            direct[i] = !actor && advices[i].length == 0
        }
        ServiceDispatcher dispatcher = new ServiceDispatcher(names, advices)
        if (actor) actors.add(dispatcher.startActor())
        Object proxy = ServiceProxyClass.create(type, target, dispatcher, methods, direct)
        if (proxy != null) {
            dispatcher.target = (ServiceDispatcher.ServiceTarget) proxy
            return proxy
        }
        // sem a subclasse gerada: o ProxyGenerator do Groovy, com o alvo pelo nome (as sobrecargas pelo runtime)
        dispatcher.target = (int i, Object[] args) -> InvokerHelper.invokeMethod(target, names[i], args)
        Map<String, Closure> impl = [:]
        for (int i = 0; i < n; i++) {
            String name = names[i]
            if (impl.containsKey(name)) continue
            int index = i
            // todos os métodos vão ao alvo, não só os interceptados: o proxy é outra instância, sem as dependências
            // injetadas (um método sem anotação rodava no proxy e via o service injetado como null)
            impl.put(name, direct[i] ? { Object[] args -> InvokerHelper.invokeMethod(target, name, args) }
                    : { Object[] args -> dispatcher.invoke(index, args) })
        }
        ProxyGenerator.INSTANCE.instantiateAggregateFromBaseClass(impl, type)
    }

    /** Os métodos que o proxy sobrescreve, um por assinatura. */
    static List<Method> proxiedMethodList(Class<?> type) {
        List<Method> result = []
        Set<String> vistos = new HashSet<>()
        for (Method m : type.methods) {
            if (proxied(m) && !m.bridge && vistos.add(m.name + Arrays.toString(m.parameterTypes))) result.add(m)
        }
        result
    }

    /** Classes comparadas com {@code !==}: o {@code !=} entre elas passa pelo runtime do Groovy, mesmo estático. */
    private static boolean proxied(Method m) {
        !Modifier.isStatic(m.modifiers) && !Modifier.isFinal(m.modifiers) && !m.synthetic &&
                m.declaringClass !== Object && m.declaringClass !== GroovyObject &&
                !m.name.contains('$') && !SKIP.contains(m.name)
    }

    static Set<String> proxiedMethods(Class<?> type) {
        Set<String> names = new LinkedHashSet<>()
        for (Method m : type.methods) {
            if (proxied(m)) names << m.name
        }
        names
    }

    static Object await(Awaitable<Object> result) {
        try {
            result.get()
        } catch (ExecutionException e) {
            throw e.cause ?: e
        }
    }
}
