package org.springframework.context

/** Compatibilidade com o {@code ApplicationEventPublisher} do Spring (o {@code mainContext} o implementa). */
interface ApplicationEventPublisher {
    void publishEvent(ApplicationEvent event)
}
