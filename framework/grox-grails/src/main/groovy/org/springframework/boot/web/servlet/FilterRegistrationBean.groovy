package org.springframework.boot.web.servlet

import jakarta.servlet.Filter
import org.springframework.core.Ordered

/**
 * {@code FilterRegistrationBean} do Spring Boot no resources.groovy: o {@code filter} roda em volta das actions
 * cujo caminho casa com {@code urlPatterns} ({@code /*}, {@code /prefixo/*}, {@code *.ext} ou exato), na ordem de
 * {@code order} (menor primeiro), depois da segurança e antes da sessão de dados. Ver {@link org.grox.web.ServletFilters}.
 */
class FilterRegistrationBean implements Ordered {
    Filter filter
    Collection<String> urlPatterns = []
    int order = Ordered.LOWEST_PRECEDENCE
    boolean enabled = true
    boolean asyncSupported
    String name
    Map<String, String> initParameters = [:]

    FilterRegistrationBean() {}

    FilterRegistrationBean(Filter filter) { this.filter = filter }

    void addUrlPatterns(String... patterns) { urlPatterns.addAll(patterns) }

    void setUrlPatterns(Collection<String> patterns) { urlPatterns = new ArrayList<>(patterns) }
}
