package org.springframework.context.event

import org.springframework.context.ApplicationEvent

/** Compatibilidade com o {@code ContextRefreshedEvent} do Spring (só o tipo: o Grox não o publica). */
class ContextRefreshedEvent extends ApplicationEvent {
    ContextRefreshedEvent(Object source) { super(source) }
}
