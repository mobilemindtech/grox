package org.grox.service

import groovy.concurrent.Actor
import groovy.transform.CompileStatic
import org.grox.core.ClassUtils

/**
 * Services singleton. Os marcados com {@code static actor = true} ficam atrás de um ator e os
 * interceptados ({@link ServiceInterceptor}: {@code @Transactional}, tenant) ganham o comportamento
 * do módulo; nesses casos o bean exposto é um proxy.
 */
class ServiceRegistry implements AutoCloseable {

    static final List<ServiceInterceptor> INTERCEPTORS =
            ServiceLoader.load(ServiceInterceptor, ServiceRegistry.classLoader).toList().sort { it.order }.asImmutable()

    /** nome → bean exposto (proxy do ator ou a própria instância) */
    final Map<String, Object> beans = [:]
    /** nome → instância real */
    final Map<String, Object> targets = [:]
    private final List<Actor> actors = []

    void register(Class<?> type) {
        String name = ClassUtils.propertyName(type)
        Object target = type.getDeclaredConstructor().newInstance()
        targets[name] = target
        boolean actor = isActor(type)
        Map<String, List<ServiceAdvice>> arounds = interceptors(type, target)
        beans[name] = actor || arounds ? ServiceProxies.create(type, target, actor, arounds, actors) : target
    }

    /** Interceptadores de cada método, na ordem (o primeiro por fora). Estático: roda para todo service, em cada subida. */
    @CompileStatic
    static Map<String, List<ServiceAdvice>> interceptors(Class<?> type, Object target) {
        Set<String> methods = ServiceProxies.proxiedMethods(type)
        Map<String, List<ServiceAdvice>> arounds = new LinkedHashMap<>()
        for (ServiceInterceptor i : INTERCEPTORS) {
            for (Map.Entry<String, ServiceAdvice> e : i.advices(type, target, methods).entrySet()) {
                List<ServiceAdvice> chain = arounds.get(e.key)
                if (chain == null) arounds.put(e.key, chain = new ArrayList<ServiceAdvice>())
                chain.add(e.value)
            }
        }
        arounds
    }

    static boolean isActor(Class<?> type) {
        ClassUtils.staticProperty(type, 'actor') == true
    }

    int getActorCount() {
        actors.size()
    }

    @Override
    void close() {
        actors*.stop()
    }
}
