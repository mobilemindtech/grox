package org.springframework.web.filter

import jakarta.servlet.Filter
import jakarta.servlet.FilterChain
import jakarta.servlet.ServletRequest
import jakarta.servlet.ServletResponse
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse

/** Compatibilidade com o {@code OncePerRequestFilter} do Spring: {@code doFilterInternal} uma vez por requisição. */
abstract class OncePerRequestFilter implements Filter {

    /** Marca de "já filtrado" por instância (no Spring, por nome do filtro): duas instâncias da mesma classe rodam as duas. */
    private final String marker = "${getClass().name}@${System.identityHashCode(this)}.FILTERED".toString()

    @Override
    final void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) {
        HttpServletRequest req = (HttpServletRequest) request
        if (req.getAttribute(marker) != null || shouldNotFilter(req)) {
            chain.doFilter(request, response)
            return
        }
        req.setAttribute(marker, Boolean.TRUE)
        try {
            doFilterInternal(req, (HttpServletResponse) response, chain)
        } finally {
            req.removeAttribute(marker)
        }
    }

    protected boolean shouldNotFilter(HttpServletRequest request) { false }

    protected boolean shouldNotFilterAsyncDispatch() { true }

    protected boolean shouldNotFilterErrorDispatch() { true }

    protected abstract void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
}
