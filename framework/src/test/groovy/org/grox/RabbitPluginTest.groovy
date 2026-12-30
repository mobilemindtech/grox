package org.grox

import com.budjb.rabbitmq.consumer.MessageContext
import com.budjb.rabbitmq.publisher.RabbitMessageProperties
import com.rabbitmq.client.AMQP
import com.rabbitmq.client.Channel
import com.rabbitmq.client.ConnectionFactory
import com.rabbitmq.client.Envelope
import org.grox.plugins.rabbitmq.RabbitConsumer
import org.grox.plugins.rabbitmq.RabbitPlugin
import org.grox.plugins.rabbitmq.RabbitPublisher
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test

import java.nio.charset.StandardCharsets

/** Plugin rabbitmq-native (publisher e declaração de filas). */
class RabbitPluginTest {

    @Test
    void 'publisher reaproveita os canais da conexao e descarta o que falhou'() {
        int abertos = 0, fechados = 0
        boolean falhar = false
        Closure<Object> novoCanal = { ->
            abertos++
            boolean aberto = true
            [basicPublish: { String ex, String rk, AMQP.BasicProperties props, byte[] body -> if (falhar) throw new IOException('canal fechado pelo broker') },
             isOpen: { aberto }, close: { aberto = false; fechados++ }] as Channel
        }
        def conexao = new Expando(createChannel: novoCanal)
        def publisher = new RabbitPublisher([default: conexao], 'default')
        20.times { publisher.send('fila', 'm' + it) }
        assert abertos == 1 && fechados == 0   // antes: 20 canais abertos e fechados (duas idas ao broker cada)
        // envios simultâneos usam canais diferentes (o Channel não é thread-safe)
        List<Thread> ts = (1..8).collect { Thread.ofVirtual().start { 10.times { publisher.send('fila', 'x') } } }
        ts*.join()
        assert abertos <= 8
        falhar = true
        try { publisher.send('fila', 'erro') } catch (IOException ignored) {}
        assert fechados == 1   // o canal com erro não volta ao pool
    }

    @Test
    void 'publisher converte o corpo e repassa as propriedades'() {
        List enviados = []
        def channel = [basicPublish: { String ex, String rk, AMQP.BasicProperties props, byte[] body -> enviados << [ex, rk, props, body] }] as Channel
        def publisher = new RabbitPublisher([:], 'default')
        publisher.send(new RabbitMessageProperties(exchange: 'app.desk', routingKey: 'tenant-1', expiration: '60000',
                body: '{"a":1}'.getBytes('UTF-8'), channel: channel))
        publisher.send { exchange = 'app'; routingKey = 'app.alertas'; body = [tipo: 'x', n: 2]; headers = [origem: 'teste']; delegate.channel = channel }
        publisher.send(new RabbitMessageProperties(routingKey: 'fila', body: 'olá', channel: channel))

        assert enviados[0][0..1] == ['app.desk', 'tenant-1'] && enviados[0][2].expiration == '60000' && enviados[0][2].contentType == null
        assert new String((byte[]) enviados[0][3], StandardCharsets.UTF_8) == '{"a":1}'
        assert enviados[1][2].contentType == 'application/json' && enviados[1][2].headers == [origem: 'teste']
        assert new String((byte[]) enviados[1][3], StandardCharsets.UTF_8) == '{"tipo":"x","n":2}'
        assert enviados[2][0] == '' && enviados[2][2].contentType == 'text/plain' && new String((byte[]) enviados[2][3], 'UTF-8') == 'olá'
        assert RabbitPublisher.convert(null, true)[0] == new byte[0]
    }

    @Test
    void 'sem configuracao ou com enabled false o plugin fica desligado'() {
        assert RabbitPlugin.start(null, getClass().classLoader) == null
        assert RabbitPlugin.start([enabled: false, connections: [[host: 'x']]], getClass().classLoader) == null
    }

    @Test
    void 'contra um broker local: declara fila com binding e publica'() {
        Assumptions.assumeTrue(brokerDisponivel(), 'RabbitMQ local (guest) indisponível')
        String fila = "grox.teste.${System.nanoTime()}"
        def plugin = RabbitPlugin.start([connections: [[name: 'defaultConnection', host: 'localhost']],
                                         exchanges  : [[name: 'grox.teste', type: 'direct', autoDelete: true]],
                                         queues     : [[name: fila, type: 'direct', autoDelete: true, exchange: 'grox.teste', binding: 'chave']]],
                getClass().classLoader)
        try {
            plugin.publisher.send('grox.teste', 'chave', [ok: true])
            def ch = plugin.connections.defaultConnection.createChannel()
            def msg = null
            for (int i = 0; i < 50 && msg == null; i++) {
                msg = ch.basicGet(fila, true)
                if (msg == null) Thread.sleep(20)
            }
            assert msg != null && new String(msg.body, 'UTF-8') == '{"ok":true}' && msg.props.contentType == 'application/json'
            ch.close()
        } finally {
            plugin.close()
        }
    }

    static class TextoConsumer {
        static rabbitConfig = [queue: 'fila']
        List recebidas = Collections.synchronizedList([])
        List eventos = []

        def handleMessage(String corpo) {
            if (corpo == 'erro') throw new IllegalStateException('falhou')
            recebidas << corpo
            'resposta'
        }

        void onFailure(MessageContext c, Throwable e) { eventos << e.message }
        void onComplete(MessageContext c) { eventos << 'fim' }
    }

    static class TiposConsumer {
        List recebidas = []

        void handleMessage(Map m, MessageContext c) { recebidas << [m, c.envelope.routingKey] }
        void handleMessage(Integer n) { recebidas << n }
        void handleMessage(byte[] b) { recebidas << b.length }
    }

    /** Canal que anota as operações, e a entrega de uma mensagem nele. */
    private static void entrega(RabbitConsumer consumer, List ops, String corpo, Map props = [:]) {
        def channel = [basicAck      : { long tag, boolean m -> ops << 'ack' },
                       basicReject   : { long tag, boolean requeue -> ops << (requeue ? 'devolve' : 'descarta') },
                       basicPublish  : { String ex, String rk, AMQP.BasicProperties p, byte[] b -> ops << [rk, new String(b, 'UTF-8'), p.correlationId] },
                       txSelect      : { ops << 'tx'; null }, txCommit: { ops << 'commit'; null }, txRollback: { ops << 'rollback'; null }] as Channel
        def p = new AMQP.BasicProperties.Builder().contentType((String) props.contentType).replyTo((String) props.replyTo).correlationId((String) props.correlationId).build()
        consumer.deliver(new MessageContext(channel: channel, envelope: new Envelope(1L, false, 'ex', 'rk'), properties: p, body: corpo.getBytes('UTF-8')))
    }

    @Test
    void 'consumer confirma depois do handler, rejeita no erro e responde ao replyTo'() {
        def publisher = new RabbitPublisher([:], 'default')
        def alvo = new TextoConsumer()
        List ops = []
        def consumer = new RabbitConsumer(alvo, TextoConsumer.rabbitConfig, publisher)
        entrega(consumer, ops, 'olá')
        entrega(consumer, ops, '{"a":1}', [contentType: 'application/json'])   // handler String recebe o texto do JSON
        assert alvo.recebidas == ['olá', '{"a":1}'] && ops == ['ack', 'ack'] && alvo.eventos == ['fim', 'fim']
        ops.clear(); alvo.eventos.clear()
        entrega(consumer, ops, 'erro')
        assert ops == ['descarta'] && alvo.eventos == ['falhou', 'fim']
        ops.clear()
        entrega(new RabbitConsumer(alvo, [queue: 'fila', retry: true], publisher), ops, 'erro')
        entrega(new RabbitConsumer(alvo, [queue: 'fila', autoAck: 'manual'], publisher), ops, 'x')
        entrega(new RabbitConsumer(alvo, [queue: 'fila', transacted: true], publisher), ops, 'x')
        entrega(new RabbitConsumer(alvo, [queue: 'fila', transacted: true], publisher), ops, 'erro')
        assert ops == ['devolve', 'tx', 'ack', 'commit', 'tx', 'rollback', 'descarta', 'commit']
        ops.clear()
        entrega(consumer, ops, 'x', [replyTo: 'volta', correlationId: '7'])
        assert ops == ['ack', ['volta', 'resposta', '7']]
    }

    @Test
    void 'consumer escolhe o handler pelo corpo e valida o rabbitConfig'() {
        def alvo = new TiposConsumer()
        def consumer = new RabbitConsumer(alvo, [queue: 'fila'], new RabbitPublisher([:], 'default'))
        List ops = []
        entrega(consumer, ops, '{"a":1}', [contentType: 'application/json'])
        entrega(consumer, ops, '42')
        entrega(consumer, ops, 'texto')
        assert alvo.recebidas == [[[a: 1], 'rk'], 42, 5] && ops == ['ack'] * 3
        [[:], [queue: 'a', exchange: 'b'], [exchange: 'b', binding: [x: 1]]].each { Map c ->
            boolean recusou = false
            try { new RabbitConsumer(alvo, c, null) } catch (IllegalStateException ignored) { recusou = true }
            assert recusou
        }
    }

    @Test
    void 'contra um broker local: consome a fila, sobrevive a erro no handler e para'() {
        Assumptions.assumeTrue(brokerDisponivel(), 'RabbitMQ local (guest) indisponível')
        String fila = "grox.teste.${System.nanoTime()}"
        def plugin = RabbitPlugin.start([connections: [[name: 'defaultConnection', host: 'localhost']],
                                         queues     : [[name: fila, autoDelete: true]]], getClass().classLoader)
        try {
            def alvo = new TextoConsumer()
            def consumer = new RabbitConsumer(alvo, [queue: fila, consumers: 2], plugin.publisher)
            consumer.start(plugin.connections.defaultConnection)
            plugin.publisher.send(fila, 'a')
            plugin.publisher.send(fila, 'erro')
            plugin.publisher.send(fila, 'b')
            for (int i = 0; i < 100 && alvo.recebidas.size() < 2; i++) Thread.sleep(20)
            assert alvo.recebidas.sort(false) == ['a', 'b']
            consumer.stop()
        } finally {
            plugin.close()
        }
    }

    static boolean brokerDisponivel() {
        try {
            new ConnectionFactory(host: 'localhost', connectionTimeout: 1000).newConnection().close()
            true
        } catch (Exception ignored) {
            false
        }
    }
}
