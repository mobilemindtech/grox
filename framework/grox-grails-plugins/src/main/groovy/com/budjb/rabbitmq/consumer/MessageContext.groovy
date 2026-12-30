package com.budjb.rabbitmq.consumer

import com.rabbitmq.client.BasicProperties
import com.rabbitmq.client.Channel
import com.rabbitmq.client.Envelope

/** A mensagem como veio do broker: {@code handleMessage(def body, MessageContext context)}. */
class MessageContext {
    Channel channel
    String consumerTag
    Envelope envelope
    BasicProperties properties
    byte[] body
}
