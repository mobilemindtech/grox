package com.budjb.rabbitmq.consumer

/** Recebe a mensagem para a qual nenhum {@code handleMessage} do consumer serve. */
interface UnsupportedMessageHandler {
    Object handleUnsupportedMessage(MessageContext messageContext)
}
