package org.grox.service

/**
 * Comportamento em volta dos métodos de um service (transação e tenant do GORM, por exemplo).
 * Descoberto por {@link ServiceLoader} ({@code META-INF/services/org.grox.service.ServiceInterceptor});
 * o de menor {@link #getOrder} fica por fora.
 */
interface ServiceInterceptor {

    int getOrder()

    /**
     * Por nome de método, o {@link ServiceAdvice} do interceptador. Vazio se nenhum método da classe é
     * interceptado. O padrão adapta o {@link #interceptors} (formato antigo, com closures).
     *
     * @param methods os métodos que o proxy atende
     */
    default Map<String, ServiceAdvice> advices(Class<?> type, Object target, Set<String> methods) {
        Map<String, ServiceAdvice> result = [:]
        interceptors(type, target, methods).each { String name, Closure c -> result[name] = ServiceAdvice.fromClosure(c) }
        result
    }

    /**
     * Formato antigo: por nome de método, um closure que recebe a chamada ({@code Closure} sem argumentos) e a
     * executa. Cada camada passa pela {@code ClosureMetaClass}; prefira {@link #advices}.
     */
    default Map<String, Closure> interceptors(Class<?> type, Object target, Set<String> methods) {
        [:]
    }
}
