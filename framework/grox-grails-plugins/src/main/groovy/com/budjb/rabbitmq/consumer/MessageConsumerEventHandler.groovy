package com.budjb.rabbitmq.consumer

/** Eventos do consumer. Os métodos também são chamados sem a interface, se existirem na classe. */
interface MessageConsumerEventHandler {
    void onReceive(MessageContext messageContext)

    void onSuccess(MessageContext messageContext)

    void onFailure(MessageContext messageContext, Throwable throwable)

    void onComplete(MessageContext messageContext)
}
