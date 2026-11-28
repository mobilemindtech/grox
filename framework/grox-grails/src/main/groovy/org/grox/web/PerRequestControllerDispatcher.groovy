package org.grox.web

import groovy.concurrent.Actor
import groovy.concurrent.Awaitable
import org.grox.http.GroxResponse

import java.util.function.Function

/** Um ator (e uma instância do controller) por requisição, descartado ao final. */
@groovy.transform.CompileStatic
class PerRequestControllerDispatcher implements ControllerDispatcher {

    private final Closure<Object> factory
    private final ControllerExecutor executor

    PerRequestControllerDispatcher(Closure<Object> factory, ControllerExecutor executor) {
        this.factory = factory
        this.executor = executor
    }

    @Override
    Awaitable<Object> submit(Invocation invocation) {
        Object instance = factory.call()
        // lambdas nativas: "as Function" criava um proxy do JDK a cada requisição
        Actor<Invocation> actor = Actor.reactor(handler(instance, executor))
        Awaitable<Object> result = actor.sendAndGet(invocation)
        result.whenComplete((Object r, Throwable e) -> actor.stop())
    }

    private static Function<Invocation, Object> handler(Object instance, ControllerExecutor executor) {
        (Invocation inv) -> executor.execute(instance, inv)
    }

    @Override
    void close() {
    }
}
