package org.springframework.core

/** Compatibilidade com o {@code Ordered} do Spring (ordem de filtros e beans: menor primeiro). */
interface Ordered {
    int HIGHEST_PRECEDENCE = Integer.MIN_VALUE
    int LOWEST_PRECEDENCE = Integer.MAX_VALUE

    int getOrder()
}
