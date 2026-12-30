package org.grox.plugins.rabbitmq

import groovy.util.logging.Slf4j
import org.grox.core.ArtefactType
import org.grox.core.ClassUtils
import org.grox.core.GroxModule

/** Plugin rabbitmq-native ({@code rabbitmq.connections}): bean {@code rabbitMessagePublisher} e consumers de {@code grails-app/rabbit-consumers}. */
@Slf4j
class RabbitModule extends GroxModule {

    RabbitPlugin rabbit
    /** Instâncias dos consumers (beans com o nome completo da classe) e a configuração de cada uma. */
    private final Map<Object, Map> targets = new IdentityHashMap<>()
    private final List<RabbitConsumer> consumers = []

    int getOrder() { 620 }

    @Override
    List<ArtefactType> getArtefactTypes() { [ArtefactType.suffix('Consumer')] }

    @Override
    void contributeBeans(Map<String, Object> beans) {
        // rabbitmq.enabled também por variável de ambiente (RABBITMQ_ENABLED=false) ou -Drabbitmq.enabled
        rabbit = config.getProperty('rabbitmq.enabled', Boolean, true) ?
                RabbitPlugin.start(config.get('rabbitmq'), runtime.application.classLoader) : null
        if (rabbit) beans.rabbitMessagePublisher = rabbit.publisher
        warnLegacyRabbit()
    }

    /** {@code static rabbitQueue} (plugin rabbitmq antigo) não consome no rabbitmq-native nem no Grox. */
    private void warnLegacyRabbit() {
        runtime.application.getArtefacts('Service').findAll { ClassUtils.staticProperty(it, 'rabbitQueue') != null }.each {
            log.warn("${it.simpleName}: static rabbitQueue é do plugin rabbitmq antigo; ignorado (como no rabbitmq-native)")
        }
    }

    /** Classes {@code *Consumer} com {@code rabbitmq.consumers.<Nome>} na configuração ou {@code static rabbitConfig}. */
    @Override
    void contributeApplicationBeans(Map<String, Object> beans) {
        targets.clear()
        runtime.application.getArtefacts('Consumer').each { Class<?> type ->
            Object c = config.get('rabbitmq.consumers.' + type.simpleName) ?: ClassUtils.staticProperty(type, 'rabbitConfig')
            if (!(c instanceof Map)) return   // outra classe com o mesmo sufixo
            Object target = type.getDeclaredConstructor().newInstance()
            beans[type.name] = target
            runtime.managedBeans << target
            targets[target] = (Map) c
        }
    }

    /** Depois do BootStrap: a primeira mensagem já encontra a aplicação pronta. */
    @Override
    void started() {
        if (!rabbit || !targets) return
        targets.each { Object target, Map c ->
            try {
                def consumer = new RabbitConsumer(target, c, rabbit.publisher)
                String name = consumer.connection ?: rabbit.publisher.defaultConnection
                def connection = rabbit.connections[name]
                if (connection == null) {
                    log.error("${consumer.name}: conexão rabbitmq '${name}' indisponível; a fila não será consumida")
                    return
                }
                consumers << consumer
                consumer.start(connection)
            } catch (Exception e) {
                log.error("${target.getClass().simpleName}: não foi possível consumir a fila: ${e.cause?.message ?: e.message}", e)
            }
        }
        log.info("Consumers rabbitmq: ${consumers*.name.sort()}")
    }

    @Override
    void stop(Shutdown shutdown) {
        consumers*.stop()
        consumers.clear()
    }

    @Override
    void release(Shutdown shutdown) {
        // também na recarga: cada geração cria os seus no contributeBeans (antes, os da anterior ficavam abertos)
        if (shutdown.generation) rabbit?.close()
    }
}
