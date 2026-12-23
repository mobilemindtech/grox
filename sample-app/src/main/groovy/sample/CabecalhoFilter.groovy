package sample

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.web.filter.OncePerRequestFilter

/** Filtro de servlet de exemplo: acrescenta o seu nome ao cabeçalho X-Filtros e, com ?barrar=nome, encerra com 403. */
class CabecalhoFilter extends OncePerRequestFilter {
    String nome

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) {
        String antes = response.getHeader('X-Filtros')
        response.setHeader('X-Filtros', antes ? "${antes},${nome}".toString() : nome)
        if (request.getParameter('barrar') == nome) {
            response.status = 403
            response.writer.write("barrado por ${nome}")
            return
        }
        chain.doFilter(request, response)
    }
}
