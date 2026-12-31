# Segurança: autenticação e usuários

Este capítulo cobre como o usuário se autentica (formulário e sessão, HTTP Basic), a página de login, os controllers de login e logout embutidos, as fontes de usuários, as senhas, o `springSecurityService`, as tags `sec:` e a API usada por um `LoginController` próprio. Tokens REST ficam em [REST, JWT e tokens](seguranca-rest.md).

## Mecanismos

| Mecanismo | Como ativar |
|---|---|
| Formulário e sessão | Sempre que a segurança está ativa |
| HTTP Basic | `useBasicAuth: true` |
| JWT ou token GORM (spring-security-rest) | `rest.active: true` (ou existir o bloco `rest`). Ver [REST, JWT e tokens](seguranca-rest.md) |

## Login por formulário

| URL | Chave | Padrão |
|---|---|---|
| Página de login | `auth.loginFormUrl` | `/login/auth` |
| Envio do formulário (POST) | `apf.filterProcessesUrl` | `/login/authenticate` |
| Campos | `apf.usernameParameter`, `apf.passwordParameter` | `username`, `password` |
| Destino depois do login | `successHandler.defaultTargetUrl` | `/` |
| Sempre ir para o destino padrão | `successHandler.alwaysUseDefault` | `false` |
| Falha | `failureHandler.defaultFailureUrl` | `/login/auth?login_error=1` |
| Logout | `logout.filterProcessesUrl` | `/logoff` |
| Depois do logout | `logout.afterLogoutUrl` | `/` |
| Logout só por POST | `logout.postOnly` | `true` |

Todas as chaves ficam sob `grails.plugin.springsecurity`.

Fluxo:

1. `GET /login/auth` mostra a página.
2. `POST /login/authenticate` com `username`, `password` e `_csrf`.
3. No sucesso, redireciona para a URL salva (a que o usuário tentou abrir) ou para `defaultTargetUrl`. O id da sessão é trocado e o token CSRF renovado.
4. Na falha, redireciona para `defaultFailureUrl`, com a mensagem traduzida em `flash.message`.
5. O logout é `POST /logoff` com `_csrf`.

### Evento de login

Depois do login pelo formulário, o Grox publica `InteractiveAuthenticationSuccessEvent` para os beans `ApplicationListener` desse tipo, como o Spring Security:

```groovy
class LoginListener implements ApplicationListener<InteractiveAuthenticationSuccessEvent> {
    void onApplicationEvent(InteractiveAuthenticationSuccessEvent e) {
        // e.authentication; o usuário já está no SecurityContextHolder
        // SecurityRequestHolder.request é a requisição do login; request.getSession(), a sessão dela
    }
}
```

Uma falha no listener vai para o log e não impede o login. Sem o módulo Grails, o mesmo momento chega aos `SecurityListener` do core por `authenticated(session, auth, request)`.

### Checagem antes da senha e eventos de falha

Para um bloqueio de login próprio ou uma auditoria de tentativas, o `DaoAuthenticationProvider` e o `ProviderManager` são declarados como no Spring Security:

```groovy
// Application.doWithSpring ou resources.groovy
bloqueioChecks(BloqueioChecks)                       // extends DefaultPreAuthenticationChecks
loginEventPublisher(DefaultAuthenticationEventPublisher)
daoAuthenticationProvider(DaoAuthenticationProvider, ref('userDetailsService')) {
    preAuthenticationChecks = ref('bloqueioChecks')
}
authenticationManager(ProviderManager, [ref('daoAuthenticationProvider')]) {
    authenticationEventPublisher = ref('loginEventPublisher')
}
```

Valem para todo login com senha (formulário, REST e Basic); "lembrar de mim" e token não passam por eles.

- **`preAuthenticationChecks`** (`UserDetailsChecker`, ou uma subclasse de `DefaultPreAuthenticationChecks`) roda antes de conferir a senha e recusa o login com uma exceção: `LockedException`, `DisabledException`, `AccountExpiredException` ou `CredentialsExpiredException` (outra `AuthenticationException` vira "usuário ou senha inválidos"). Recebe o `UserDetails` do `userDetailsService` da app, ou um `GrailsUser` com o id. Só roda para usuários que existem.
- **Eventos:** com um `authenticationEventPublisher` no `ProviderManager`, cada tentativa publica `AuthenticationSuccessEvent` ou uma subclasse de `AbstractAuthenticationFailureEvent` (`AuthenticationFailureBadCredentialsEvent`, `...LockedEvent`, `...DisabledEvent`, `...ExpiredEvent`, `...CredentialsExpiredEvent`), com `exception` e o username digitado em `authentication.principal`, sem a senha. Sem o publisher não há eventos, como no Spring Security.
- **`SecurityRequestHolder.request`** é a requisição do login também no `userDetailsService` e nas checagens.
- O `loginThrottle` do Grox continua ativo e vem antes: um login recusado por ele publica `AuthenticationFailureLockedEvent`. Quem tem o próprio bloqueio pode desligá-lo com `grox.security.loginThrottle.enabled: false`.

Sem o módulo Grails, os `SecurityListener` do core têm `preAuthenticate(user)` e `attempted(username, auth, error)`.

As estratégias de sessão do Spring (`ChangeSessionIdAuthenticationStrategy`, `RegisterSessionAuthenticationStrategy`, `CompositeSessionAuthenticationStrategy`) podem ser declaradas no `resources.groovy`, mas o Grox não as usa: o id da sessão é sempre trocado no login, e o limite de sessões vem de `maximumSessions`.

### A página de login

Se existir `views/login/auth.gsp`, ela é usada; senão, uma página padrão do framework. O modelo tem:

| Variável | Conteúdo |
|---|---|
| `postUrl` | URL do POST |
| `usernameParameter`, `passwordParameter` | Nomes dos campos |
| `csrfParameter`, `csrfToken` | Campo e valor do CSRF |
| `errorMessage` | Mensagem da última falha |

```html
<form action="${postUrl}" method="POST">
  <g:if test="${errorMessage}"><p class="erro">${errorMessage}</p></g:if>
  <input name="${usernameParameter}"/>
  <input type="password" name="${passwordParameter}"/>
  <input type="hidden" name="${csrfParameter}" value="${csrfToken}"/>
  <button>Entrar</button>
</form>
```

A página é renderizada com `controllerName`/`params.controller` = `login` e `actionName`/`params.action` = `auth` (templates relativos resolvem em `views/login/`), e com sessão de dados aberta (layouts que leem associações lazy funcionam).

### Controllers embutidos

Sem um `LoginController` da aplicação, o Grox faz o papel do controller do plugin:

- `/login` e `/login/index` redirecionam para `/login/auth` (ou para o `defaultTargetUrl`, se já logado);
- `/login/authfail` é aceito;
- a falha de login coloca a mensagem em `flash.message`.

Sem um `LogoutController` da aplicação, `/logout` e `/logout/index` (inclusive com id, como `<g:link controller="logout">`) fazem o logout como o `/logoff`: com `postOnly: true`, respondem 405 a GET, e o POST com sessão exige o `_csrf`.

Um `LoginController` ou `LogoutController` da aplicação é respeitado.

## HTTP Basic

```yaml
grails.plugin.springsecurity.useBasicAuth: true
grails.plugin.springsecurity.basic.realmName: Minha App   # padrão: Grox
```

Autentica a cada requisição, sem sessão. Útil para APIs internas e testes.

## Contas e mensagens

O login falha se `enabled` for `false` ou se `accountLocked`, `accountExpired` ou `passwordExpired` forem `true`. Cada caso tem a sua mensagem:

| Código | Padrão (pt) |
|---|---|
| `springSecurity.errors.login.fail` | Usuário ou senha inválidos. |
| `springSecurity.errors.login.disabled` | Sua conta está desativada. |
| `springSecurity.errors.login.locked` | Sua conta está bloqueada. |
| `springSecurity.errors.login.expired` | Sua conta expirou. |
| `springSecurity.errors.login.passwordExpired` | Sua senha expirou. |
| `springSecurity.errors.login.throttled` | Login bloqueado por {0} minutos depois de {1} tentativas com senha errada... |

O tempo de resposta é o mesmo para usuário inexistente (há uma verificação de senha falsa com o mesmo custo), para não revelar quais usuários existem.

## Bloqueio de login *(extensão Grox)*

Senhas erradas seguidas bloqueiam o login. Bloqueado, o usuário não entra **nem com a senha certa** até o prazo acabar. O limite e o prazo são configuráveis:

```yaml
grox:
  security:
    loginThrottle:
      enabled: true            # padrão
      maxAttempts: 5           # falhas do mesmo IP para o usuário (0 desliga)
      maxAttemptsPerUser: 20   # falhas do usuário, de qualquer IP (0 desliga)
      windowSeconds: 300       # janela em que as falhas se somam
      lockSeconds: 300         # duração do bloqueio (padrão: windowSeconds)
      store: redis             # padrão: o mesmo da sessão (redis ou memory)
      keyPrefix: "app:login:"  # padrão: o da sessão, com login: no lugar de session:
```

- A falha que atinge um dos limites bloqueia por `lockSeconds` **a partir dela**: o par (IP, usuário) pelo `maxAttempts`, ou o usuário em qualquer IP pelo `maxAttemptsPerUser`. Não há limite só por IP: atrás de um proxy, todos teriam o mesmo.
- Login certo zera as falhas do usuário.
- O usuário é o texto digitado, sem diferenciar maiúsculas, exista ou não: um usuário inexistente se comporta como um real.
- Vale para formulário, REST e Basic. O formulário mostra `springSecurity.errors.login.throttled`, com `{0}` minutos de bloqueio e `{1}` tentativas, e o `LoginController` da app recebe uma `LockedException` (em `SPRING_SECURITY_LAST_EXCEPTION`, como uma conta bloqueada). REST e Basic respondem `429` com `Retry-After`. "Lembrar de mim" e token não passam pela senha e não são bloqueados.
- No Redis, os bloqueios valem para todos os nós e sobrevivem a reinício; o prefixo separa as apps que usam o mesmo servidor. Se o Redis falhar, o login segue sem bloqueio (um erro da infraestrutura nunca impede o acesso). Em memória, cada nó tem os seus.

Um sistema interno pode ser mais rígido que um aberto ao público:

```yaml
# 3 senhas erradas do usuário em 15 min, de qualquer IP, bloqueiam por 30 min
grox.security.loginThrottle:
  maxAttempts: 3
  maxAttemptsPerUser: 3
  windowSeconds: 900
  lockSeconds: 1800
```

### Ver e liberar os bloqueios

O bean `loginThrottle` lista os bloqueios ativos e libera antes do prazo, para uma tela de administração da app (ou pelo console):

```groovy
class UserController {
    def loginThrottle

    def bloqueios() {
        // [[username: 'ana', ip: null, secondsLeft: 1712], [username: 'ana', ip: '10.0.0.7', secondsLeft: 1700]]
        // ip null: o bloqueio do usuário, em qualquer IP
        [bloqueados: loginThrottle.locked()]
    }

    def liberarLogin(String username) {
        loginThrottle.unlock(username)   // tira os bloqueios e zera as falhas; true se havia bloqueio
        redirect action: 'bloqueios'
    }
}
```

Proteja essas actions com uma regra só para administradores. No Grails o bean não existe: `loginThrottle` fica null.

## Fontes de usuários

Os usuários são procurados nesta ordem:

1. um bean `userDetailsService` da aplicação (service ou `resources.groovy`);
2. os `users` do yml (ou `security { user ... }` da DSL de projeto);
3. as domain classes de `userLookup`.

### Usuários no yml *(extensão Grox)*

```yaml
grails:
  plugin:
    springsecurity:
      users:
        - {username: suporte, password: '{noop}suporte', roles: [ROLE_ADMIN]}
```

Úteis em desenvolvimento e em apps pequenas. Em produção, guarde a senha codificada (`{bcrypt}...`).

### Domain classes

No padrão do `s2-quickstart`:

```groovy
class User {
    String username
    String password
    String tenantId
    boolean enabled = true
    boolean accountExpired
    boolean accountLocked
    boolean passwordExpired

    static constraints = {
        username blank: false, unique: true
        password blank: false
        tenantId nullable: true
    }
    Set<Role> getAuthorities() { UserRole.findAllByUser(this)*.role as Set }
    def beforeInsert() { encodePassword() }
    def beforeUpdate() { if (isDirty('password')) encodePassword() }
    protected void encodePassword() { password = Passwords.encode(password) }
}
class Role { String authority }
class UserRole { User user; Role role }
```

```yaml
grails:
  plugin:
    springsecurity:
      userLookup:
        userDomainClassName: app.User
        authorityJoinClassName: app.UserRole
        tenantPropertyName: tenantId          # extensão Grox: tenant do usuário
      authority:
        className: app.Role
```

| Chave em `userLookup` | Padrão |
|---|---|
| `usernamePropertyName` | `username` |
| `passwordPropertyName` | `password` |
| `enabledPropertyName` | `enabled` |
| `accountExpiredPropertyName` | `accountExpired` |
| `accountLockedPropertyName` | `accountLocked` |
| `passwordExpiredPropertyName` | `passwordExpired` |
| `authoritiesPropertyName` | `authorities` |
| `tenantPropertyName` *(extensão Grox)* | `tenantId` |

`authority.nameField` (padrão `authority`) é o nome da propriedade da role. A junção é descoberta pelas propriedades do tipo `User` e `Role`; sem `authorityJoinClassName`, vale a propriedade `authorities` do usuário. As roles são lidas numa consulta só.

### `userDetailsService` próprio

Duas formas:

```groovy
// API do Grox
class MeusUsuarios implements org.grox.security.UserDetailsService { ... }

// estilo Spring Security (LDAP, outro banco...)
class LdapUserDetailsService implements GrailsUserDetailsService {
    UserDetails loadUserByUsername(String username) {
        def u = buscar(username)
        if (!u) throw new UsernameNotFoundException(username)
        new GrailsUser(u.login, u.hash, true, true, true, true,
                [new SimpleGrantedAuthority('ROLE_USER')], u.id)
    }
    UserDetails loadUserByUsername(String username, boolean loadRoles) { loadUserByUsername(username) }
}
// resources.groovy: userDetailsService(LdapUserDetailsService)
```

No estilo Spring, `UsernameNotFoundException` (e `NoStackUsernameNotFoundException`) significa usuário inexistente, e id e tenant vêm das propriedades `id` e `tenantId` do `UserDetails`.

## Senhas

As senhas ficam no formato do `DelegatingPasswordEncoder` do spring-security-core, então Grails e Grox leem o mesmo banco.

| `password.algorithm` | Grava | Lê também |
|---|---|---|
| `bcrypt` (padrão) | `{bcrypt}$2a$...` (`password.bcrypt.logrounds`, padrão 10) | `$2a$...` sem prefixo |
| `SHA-256`, `SHA-512`, `SHA-1`, `MD5` | `{SHA-256}hash` sem sal, como o Grails 8, com `password.hash.iterations` repetições e base64 se `password.encodeHashAsBase64` | `{SHA-256}{sal}hash` |
| `{noop}texto` | | Só para desenvolvimento |

Para codificar: `springSecurityService.encodePassword(raw)` ou `org.grox.security.Passwords.encode(raw)`. Codifique sempre que a senha mudar (`isDirty('password')`, como acima); `Passwords.isEncoded(x)` só reconhece hashes (bcrypt, ou digest com o tamanho certo), nunca `{noop}`, porque o valor pode vir do usuário. pbkdf2, scrypt e argon2 não são suportados.

### `passwordEncoder` da aplicação

Um bean `passwordEncoder` que implemente o `PasswordEncoder` do Spring Security (`DelegatingPasswordEncoder`, `BCryptPasswordEncoder`, `MessageDigestPasswordEncoder`, ou um próprio) substitui o `password.algorithm` no login e no `encodePassword`.

Se ele pedir `upgradeEncoding(hash)` (hash antigo), o login bem-sucedido chama o bean `userDetailsPasswordService` (`UserDetailsPasswordService.updatePassword(user, novoHash)`), como o `DaoAuthenticationProvider`. O upgrade só acontece depois das checagens de conta. Os dois beans também são lidos de um `DaoAuthenticationProvider` declarado em `doWithSpring` ou no `resources.groovy`.

## No código da aplicação

### `springSecurityService`

| Membro | |
|---|---|
| `currentUser` | A domain class do usuário logado, pelo id do principal ou, sem id, pelo username (`null` se não existir) |
| `principal` | `GroxUser` (`username`, `authorities*.authority`, `roles`, `id`, `tenantId`); sem login, a String `'anonymousUser'` |
| `loggedIn` | `true`/`false` |
| `authentication` | A autenticação; `null` sem login |
| `encodePassword(raw)` | Codifica |
| `reauthenticate(username)` | Troca o usuário da sessão (renova id da sessão e CSRF) |

`principal as GrailsUser` (ou `as UserDetails`) converte o `GroxUser`, com o id e sem a senha.

Nos controllers também existem `isLoggedIn()`, `getPrincipal()` e `getAuthenticatedUser()`. A autenticação é propagada para services-ator e tarefas assíncronas.

### `SpringSecurityUtils`

```groovy
SpringSecurityUtils.ifAllGranted('ROLE_A,ROLE_B')
SpringSecurityUtils.ifAnyGranted('ROLE_A,ROLE_B')
SpringSecurityUtils.ifNotGranted('ROLE_X')
SpringSecurityUtils.principalAuthorities
SpringSecurityUtils.securityConfig.userLookup.userDomainClassName   // ConfigObject com as chaves do plugin
```

### Tags `sec:`

| Tag | |
|---|---|
| `<sec:ifLoggedIn>`, `<sec:ifNotLoggedIn>` | Corpo conforme o login |
| `<sec:ifAllGranted roles="ROLE_A,ROLE_B">`, `ifAnyGranted`, `ifNotGranted` | Por roles |
| `<sec:username/>` | Nome do usuário (escapado) |
| `<sec:loggedInUserInfo field="tenantId"/>` | Propriedade do principal |
| `<sec:access expression="hasRole('ADMIN')">`, `<sec:access url="/admin">`, `<sec:noAccess ...>` | Pela expressão ou pela regra da URL |
| `<sec:csrfInput/>`, `${sec.csrfToken()}` | Campo e valor do CSRF |

`sec:link` não existe. As tags ficam no módulo do plugin spring-security (`grox-grails-plugins`); fora dele, use `request.userPrincipal`.

`request.userPrincipal` e `request.remoteUser` devolvem o usuário autenticado; `request.isUserInRole` é sempre `false` (use as tags ou o `SpringSecurityUtils`).

### `LoginController` próprio

Para apps que reescreveram o controller do spring-security-core, o Grox oferece:

- `SecurityContextHolder.context.authentication` (get, set e `clearContext()`);
- `HttpSessionRequestCache` e `SavedRequest` (a URL salva);
- `session[WebAttributes.AUTHENTICATION_EXCEPTION]` e `SpringSecurityUtils.SPRING_SECURITY_LAST_USERNAME_KEY`, com a exceção da falha (`BadCredentialsException`, `LockedException`, `DisabledException`...);
- `SpringSecurityUtils.securityConfig`;
- `authenticationTrustResolver`;
- `sessionRegistry` (ver [Sessão HTTP](sessao.md#sessionregistry));
- `springSecurityService.isAjax(request)`.

## Diferenças para o Grails

| Recurso | Grox |
|---|---|
| `authentication` sem login | `null` (no Spring, um `AnonymousAuthenticationToken`; a classe existe para comparações com `instanceof`) |
| Usuários no yml, `tenantPropertyName`, limite de tentativas | *(extensão Grox)* |
| Remember-me, switch user, OAuth2/OIDC, LDAP pronto, Digest | ❌ (LDAP via `userDetailsService` próprio) |
| Hierarquia de roles, grupos, ACL | ❌ |
| pbkdf2, scrypt, argon2 | ❌ |
| `sec:link` | ❌ |
| `isUserInRole` | Sempre `false` |

## Veja também

- [Segurança: regras de acesso](seguranca-regras.md)
- [Segurança: REST, JWT e tokens](seguranca-rest.md)
- [Segurança: CSRF e proteções](seguranca-protecoes.md)
- [Multi-tenancy](multi-tenancy.md)
- [Sessão HTTP](sessao.md)
