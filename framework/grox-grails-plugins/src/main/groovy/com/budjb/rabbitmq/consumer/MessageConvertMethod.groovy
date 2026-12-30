package com.budjb.rabbitmq.consumer

/** Conversão do corpo: pelo tipo do handler ({@code ALWAYS}, o padrão), só pelo content type ({@code HEADER}) ou nenhuma. */
enum MessageConvertMethod {
    DISABLED, HEADER, ALWAYS
}
