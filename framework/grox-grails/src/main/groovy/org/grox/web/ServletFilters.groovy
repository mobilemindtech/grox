package org.grox.web

import jakarta.servlet.Filter
import jakarta.servlet.FilterChain
import jakarta.servlet.ServletRequest
import jakarta.servlet.ServletResponse
import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.web.servlet.FilterRegistrationBean

/**
 * Filtros de servlet registrados com {@code FilterRegistrationBean} (resources.groovy), em volta da action (e das
 * views fora de action): mesma thread, com a autenticação já resolvida e antes da sessão de dados, como um filtro
 * depois do Spring Security no Grails. Um filtro que não chama {@code chain.doFilter} encerra a requisição com a
 * resposta que escreveu. Não envolvem a continuação de actions assíncronas.
 */
class ServletFilters {

    final List<FilterRegistrationBean> registrations

    ServletFilters(Collection<Object> beans) {
        registrations = beans.findAll { it instanceof FilterRegistrationBean && it.enabled && it.filter != null }
                .sort { ((FilterRegistrationBean) it).order } as List<FilterRegistrationBean>
    }

    boolean isEmpty() { registrations.isEmpty() }

    /** Roda {@code body} dentro dos filtros que casam com o caminho; devolve o resultado dele (null se um filtro o barrou). */
    Object around(HttpServletRequest request, ServletResponse response, Closure body) {
        if (registrations.isEmpty()) return body.call()
        String path = request.requestURI?.substring(request.contextPath?.length() ?: 0) ?: '/'
        List<Filter> filters = registrations.findAll { matches(it.urlPatterns, path) }*.filter
        if (filters.isEmpty()) return body.call()
        Object[] result = new Object[1]
        new Chain(filters, { result[0] = body.call() }).doFilter(request, response)
        result[0]
    }

    static boolean matches(Collection<String> patterns, String path) {
        if (!patterns) return true   // sem urlPatterns o Spring Boot mapeia /*
        patterns.any { String p ->
            if (p == '/*' || p == '/') return true
            if (p.endsWith('/*')) {
                String prefix = p[0..-3]
                return path == prefix || path.startsWith(prefix + '/')
            }
            if (p.startsWith('*.')) return path.endsWith(p.substring(1))
            path == p
        }
    }

    private static class Chain implements FilterChain {
        final List<Filter> filters
        final Closure end
        int next

        Chain(List<Filter> filters, Closure end) { this.filters = filters; this.end = end }

        @Override
        void doFilter(ServletRequest request, ServletResponse response) {
            if (next < filters.size()) filters[next++].doFilter(request, response, this)
            else end.call()
        }
    }
}
