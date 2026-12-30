package com.budjb.rabbitmq.consumer

/** Confirmação da mensagem: {@code POST} (padrão) depois do handler, {@code ALWAYS} pelo broker na entrega, {@code MANUAL} pelo handler. */
enum AutoAck {
    MANUAL, ALWAYS, POST
}
