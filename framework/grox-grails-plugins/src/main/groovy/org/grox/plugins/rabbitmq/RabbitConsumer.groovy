package org.grox.plugins.rabbitmq

import com.budjb.rabbitmq.consumer.AutoAck
import com.budjb.rabbitmq.consumer.MessageContext
import com.budjb.rabbitmq.consumer.MessageConvertMethod
import com.budjb.rabbitmq.consumer.UnsupportedMessageHandler
import com.budjb.rabbitmq.publisher.RabbitMessageProperties
import com.budjb.rabbitmq.publisher.RabbitMessagePublisher
import com.rabbitmq.client.AMQP
import com.rabbitmq.client.Channel
import com.rabbitmq.client.DefaultConsumer
import com.rabbitmq.client.Envelope
import groovy.json.JsonSlurper
import groovy.util.logging.Slf4j
import org.codehaus.groovy.runtime.InvokerHelper
import org.grox.data.Persistence

import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/**
 * Um consumer de {@code grails-app/rabbit-consumers}: consome a fila (ou a exchange, por uma fila anônima) do seu
 * {@code static rabbitConfig} e entrega cada mensagem ao {@code handleMessage} do tipo do corpo, numa sessão Hibernate
 * disponível. Um canal por consumer concorrente ({@code consumers}), e uma mensagem por vez em cada canal.
 */
@Slf4j
class RabbitConsumer {

    final Object target
    final String queue
    final String exchange
    final Object binding
    final String match
    final int consumers
    final int prefetchCount
    final AutoAck autoAck
    final MessageConvertMethod convert
    final boolean retry
    final boolean transacted
    final String connection
    /** {@code handleMessage} por tipo do primeiro parâmetro. */
    final Map<Class<?>, Method> handlers = [:]

    private final RabbitMessagePublisher publisher
    private final List<Delivery> deliveries = []

    RabbitConsumer(Object target, Map config, RabbitMessagePublisher publisher) {
        this.target = target
        this.publisher = publisher
        queue = config.queue?.toString()
        exchange = config.exchange?.toString()
        binding = config.binding
        match = config.match?.toString()?.toLowerCase()
        consumers = (config.consumers ?: 1) as int
        prefetchCount = config.prefetchCount == null ? 1 : config.prefetchCount as int
        convert = option(MessageConvertMethod, config.convert, MessageConvertMethod.ALWAYS)
        retry = config.retry as boolean
        transacted = config.transacted as boolean
        // o canal com transação confirma junto com ela, como no plugin
        autoAck = transacted ? AutoAck.POST : option(AutoAck, config.autoAck, AutoAck.POST)
        connection = config.connection?.toString()
        if (!queue == !exchange) throw new IllegalStateException("${name}: rabbitConfig precisa de queue ou de exchange (só um dos dois)")
        if (exchange && binding instanceof Map && !(match in ['any', 'all'])) throw new IllegalStateException("${name}: match deve ser 'any' ou 'all'")
        for (Method m : target.getClass().methods) {
            if (m.name != 'handleMessage' || m.bridge || Modifier.isStatic(m.modifiers) || !(m.parameterCount in [1, 2])) continue
            if (m.parameterCount == 2 && !m.parameterTypes[1].isAssignableFrom(MessageContext)) continue
            if (handlers.put(m.parameterTypes[0], m) != null) throw new IllegalStateException("${name}: mais de um handleMessage(${m.parameterTypes[0].simpleName})")
        }
        if (!handlers) throw new IllegalStateException("${name}: nenhum método handleMessage(corpo) ou handleMessage(corpo, MessageContext)")
    }

    String getName() { target.getClass().simpleName }

    /** Enum ou o nome dele (na configuração em YAML). */
    private static <E extends Enum<E>> E option(Class<E> type, Object value, E defaultValue) {
        value == null ? defaultValue : (type.isInstance(value) ? (E) value : Enum.valueOf(type, value.toString().toUpperCase()))
    }

    void start(Object rabbitConnection) {
        consumers.times {
            def channel = (Channel) rabbitConnection.createChannel()
            String source = queue ?: anonymousQueue(channel)
            channel.basicQos(prefetchCount)
            def delivery = new Delivery(channel)
            deliveries << delivery
            channel.basicConsume(source, autoAck == AutoAck.ALWAYS, delivery)
        }
    }

    private String anonymousQueue(Channel channel) {
        String q = channel.queueDeclare().queue
        if (binding instanceof Map) channel.queueBind(q, exchange, '', ((Map) binding) + ['x-match': match])
        else channel.queueBind(q, exchange, binding?.toString() ?: '')
        q
    }

    /** Para de receber e espera a mensagem em andamento; as que não foram confirmadas voltam à fila. */
    void stop(long timeoutMillis = 10_000) {
        long limit = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        deliveries.each { it.cancel() }
        deliveries.each { it.close(Math.max(0L, limit - System.nanoTime())) }
        deliveries.clear()
    }

    private class Delivery extends DefaultConsumer {
        private final ReentrantLock busy = new ReentrantLock()
        private volatile boolean stopping

        Delivery(Channel channel) { super(channel) }

        @Override
        void handleDelivery(String consumerTag, Envelope envelope, AMQP.BasicProperties properties, byte[] body) {
            busy.lock()
            try {
                // já entregue ao cliente quando o consumer parou: sem confirmação, volta à fila
                if (stopping && autoAck != AutoAck.ALWAYS) return
                deliver(new MessageContext(channel: channel, consumerTag: consumerTag, envelope: envelope, properties: properties, body: body))
            } catch (Throwable e) {
                // uma exceção aqui fecharia o canal e o consumer pararia de receber
                log.error("${name}: falha ao tratar a mensagem", e)
            } finally {
                busy.unlock()
            }
        }

        @Override
        void handleCancel(String consumerTag) {
            log.warn("${name}: consumo cancelado pelo broker (a fila ${queue ?: exchange} foi apagada?)")
        }

        void cancel() {
            stopping = true
            try {
                if (channel.open && consumerTag) channel.basicCancel(consumerTag)
            } catch (Exception e) {
                log.debug("${name}: ${e.message}")
            }
        }

        void close(long nanos) {
            boolean idle = busy.tryLock(nanos, TimeUnit.NANOSECONDS)
            if (!idle) log.warn("${name}: mensagem ainda em andamento; a fila a entregará de novo")
            try {
                if (channel.open) channel.close()
            } catch (Exception e) {
                log.debug("${name}: ${e.message}")
            } finally {
                if (idle) busy.unlock()
            }
        }
    }

    /** Entrega a mensagem e a confirma; com erro no handler, rejeita ({@code retry: true} a devolve à fila). */
    void deliver(MessageContext context) {
        Channel channel = context.channel
        long tag = context.envelope.deliveryTag
        Object response
        event('onReceive', context)
        try {
            if (transacted) channel.txSelect()
            response = Persistence.withSessionIfAvailable { invoke(context) }
            if (autoAck == AutoAck.POST) channel.basicAck(tag, false)
            if (transacted) channel.txCommit()
            event('onSuccess', context)
        } catch (Throwable thrown) {
            Throwable e = thrown instanceof InvocationTargetException && thrown.cause ? thrown.cause : thrown
            log.error("${name}: erro no handler da mensagem${autoAck == AutoAck.POST ? (retry ? ' (devolvida à fila)' : ' (descartada)') : ''}", e)
            if (transacted) channel.txRollback()
            if (autoAck == AutoAck.POST) {
                channel.basicReject(tag, retry)
                if (transacted) channel.txCommit()   // a rejeição também faz parte da transação do canal
            }
            event('onFailure', context, e)
            return
        } finally {
            event('onComplete', context)
        }
        if (context.properties?.replyTo && response != null) {
            try {
                publisher.send(new RabbitMessageProperties(channel: channel, routingKey: context.properties.replyTo,
                        correlationId: context.properties.correlationId, body: response))
            } catch (Exception e) {
                log.error("${name}: falha ao responder em ${context.properties.replyTo}", e)
            }
        }
    }

    private void event(String method, Object... args) {
        if (target.respondsTo(method, args)) InvokerHelper.invokeMethod(target, method, args)
    }

    private Object invoke(MessageContext context) {
        List found = convertBody(context)
        if (!found && handlers[byte[]]) found = [handlers[byte[]], context.body]
        if (!found && handlers[MessageContext]) found = [handlers[MessageContext], context]
        if (!found) {
            if (target instanceof UnsupportedMessageHandler) return ((UnsupportedMessageHandler) target).handleUnsupportedMessage(context)
            throw new IllegalStateException("nenhum handleMessage para a mensagem (${context.properties?.contentType ?: 'sem content type'}); há para ${handlers.keySet()*.simpleName}")
        }
        Method m = (Method) found[0]
        m.invoke(target, m.parameterCount == 2 ? [found[1], context] as Object[] : [found[1]] as Object[])
    }

    /** @return [handler, corpo convertido] ou null. Primeiro a conversão do content type, depois (ALWAYS) a que servir a um handler. */
    private List convertBody(MessageContext context) {
        if (convert == MessageConvertMethod.DISABLED || context.body == null) return null
        String contentType = context.properties?.contentType?.toLowerCase()
        String mime = contentType?.tokenize(';')?.getAt(0)?.trim()
        String text = new String(context.body, charset(contentType, context.properties?.contentEncoding))
        List<String> order = mime == 'application/json' ? ['json'] : (mime == 'text/plain' ? ['text'] : [])
        if (convert == MessageConvertMethod.ALWAYS) order = (order + ['json', 'number', 'text']).unique()
        for (String kind : order) {
            Object value = null
            if (kind == 'json' && handlers.keySet().any { Map.isAssignableFrom(it) || Collection.isAssignableFrom(it) || (it == Object && mime == 'application/json') }) {
                try { value = new JsonSlurper().parseText(text) } catch (Exception ignored) {}
            } else if (kind == 'number' && text ==~ /-?\d{1,18}/) {
                if (handlers[Integer] && text.toLong() == text.toLong().intValue()) return [handlers[Integer], text.toInteger()]
                if (handlers[Long]) return [handlers[Long], text.toLong()]
            } else if (kind == 'text') {
                value = text
            }
            Method m = value == null ? null : handlerFor(value)
            if (m) return [m, value]
        }
        null
    }

    private Method handlerFor(Object value) {
        (Method) (handlers.find { it.key != Object && it.key.isInstance(value) }?.value ?: handlers[Object])
    }

    private static Charset charset(String contentType, String encoding) {
        String declared = contentType ? (contentType =~ /charset="?([^";\s]+)/).with { it.find() ? it.group(1) : null } : null
        for (String c : [declared, encoding]) {
            try { if (c) return Charset.forName(c) } catch (IllegalArgumentException ignored) {}
        }
        StandardCharsets.UTF_8
    }
}
