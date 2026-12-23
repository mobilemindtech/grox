package org.grox.security

import org.grox.http.GroxSession

/**
 * Eventos do {@link SecurityFilter} para outras APIs (o plugin spring-security guarda a exceção
 * do login na sessão e publica o {@code RestTokenCreationEvent}). Os métodos têm implementação vazia.
 */
interface SecurityListener {

    /**
     * Checagem da conta em todo login com senha (formulário, REST e Basic), antes de conferir a senha: um código de
     * erro ({@code springSecurity.errors.login.*}) recusa o login; null segue. Só para usuários que existem.
     */
    default String preAuthenticate(GroxUser user) { null }

    /**
     * Resultado de todo login com senha (formulário, REST e Basic): {@code auth} se aceito, senão {@code error}. A
     * requisição está em {@link SecurityFilter#LOGIN_REQUEST}. Uma exceção aqui vai para o log e não muda o resultado.
     */
    default void attempted(String username, Authentication auth, String error) {}

    /** Login por formulário recusado; {@code error} é o código da mensagem ({@code springSecurity.errors.login.*}). */
    default void loginFailed(GroxSession session, String error, String username) {}

    /** Login por formulário aceito, antes de gravar a autenticação na sessão. */
    default void loginSucceeded(GroxSession session) {}

    /**
     * Login por formulário gravado na sessão; roda com o usuário autenticado ({@link SecurityContextHolder}).
     * Uma exceção aqui vai para o log e não desfaz o login.
     */
    default void authenticated(GroxSession session, Authentication auth, org.grox.http.GroxRequest request) {}

    /** Token REST emitido; roda com o usuário já autenticado ({@link SecurityContextHolder}). */
    default void tokenIssued(GroxUser user, String accessToken, String refreshToken, Integer expiration) {}
}
