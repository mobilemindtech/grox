package org.grox.service

/** Uma chamada de service em andamento, vista por um {@link ServiceAdvice}. */
interface ServiceInvocation {

    /** Segue para o próximo interceptador ou, no fim da cadeia, para o método do service. */
    Object proceed() throws Throwable

    String getMethodName()

    Object[] getArguments()
}
