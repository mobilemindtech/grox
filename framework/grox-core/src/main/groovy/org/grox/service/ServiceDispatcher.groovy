package org.grox.service

import groovy.concurrent.Actor
import groovy.transform.CompileStatic
import org.grox.core.ContextPropagation

import java.util.function.Function

/**
 * O que o proxy de um service chama nos métodos interceptados ou de ator: a cadeia de {@link ServiceAdvice} do
 * método e, no fim, o alvo pelo {@link ServiceTarget} (no proxy gerado, uma chamada direta ao método).
 */
@CompileStatic
final class ServiceDispatcher {

    /** Chama o método {@code i} do alvo com os argumentos. */
    @FunctionalInterface
    static interface ServiceTarget {
        Object call(int method, Object[] args)
    }

    final String[] names
    final ServiceAdvice[][] advices
    ServiceTarget target
    private Actor<ServiceCall> actor

    ServiceDispatcher(String[] names, ServiceAdvice[][] advices) {
        this.names = names
        this.advices = advices
    }

    /** Com {@code static actor = true}: as chamadas viram mensagens, com o contexto propagado. */
    Actor<ServiceCall> startActor() {
        Function<ServiceCall, Object> handler = (ServiceCall call) -> ContextPropagation.bind(call.context()) { dispatch(call.method(), call.args()) }
        actor = Actor.reactor(handler)
    }

    /** Chamado pelo proxy. */
    Object invoke(int method, Object[] args) {
        actor != null ? ServiceProxies.await(actor.sendAndGet(new ServiceCall(method, args, ContextPropagation.capture())))
                : dispatch(method, args)
    }

    /** Não se chama {@code run}: dentro de uma closure, o nome resolveria para {@code Closure.run()}. */
    Object dispatch(int method, Object[] args) {
        ServiceAdvice[] chain = advices[method]
        chain.length == 0 ? target.call(method, args) : new Chain(this, chain, 0, method, args).proceed()
    }

    private static final class Chain implements ServiceInvocation {
        private final ServiceDispatcher dispatcher
        private final ServiceAdvice[] chain
        private final int index
        private final int method
        private final Object[] args

        Chain(ServiceDispatcher dispatcher, ServiceAdvice[] chain, int index, int method, Object[] args) {
            this.dispatcher = dispatcher
            this.chain = chain
            this.index = index
            this.method = method
            this.args = args
        }

        @Override
        Object proceed() {
            index < chain.length ? chain[index].invoke(new Chain(dispatcher, chain, index + 1, method, args))
                    : dispatcher.target.call(method, args)
        }

        @Override
        String getMethodName() { dispatcher.names[method] }

        @Override
        Object[] getArguments() { args }
    }
}
