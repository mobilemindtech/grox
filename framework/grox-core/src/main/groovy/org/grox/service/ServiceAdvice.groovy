package org.grox.service

/**
 * Comportamento em volta de um método de service (transação, tenant): recebe a chamada e decide quando
 * (e se) prosseguir com {@link ServiceInvocation#proceed}. Interface funcional: os interceptadores do framework
 * são lambdas, chamadas direto, sem a {@code ClosureMetaClass}.
 */
@FunctionalInterface
interface ServiceAdvice {
    /** {@code throws Throwable}: um advice escrito em Groovy dinâmico vira proxy do JDK, que embrulharia as exceções checadas. */
    Object invoke(ServiceInvocation call) throws Throwable

    /** Adapta o formato antigo do {@link ServiceInterceptor#interceptors}: a closure recebe a chamada como closure. */
    @groovy.transform.CompileStatic
    static ServiceAdvice fromClosure(Closure around) {
        (ServiceInvocation call) -> around.call({ -> call.proceed() })
    }
}
