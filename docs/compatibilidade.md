# Compatibilidade com o Grails

Legenda: ✅ suportado · 🟡 parcial · ❌ ausente (ver [roadmap](roadmap.md))

## Estrutura e convenções

| Recurso | | Observação |
|---|---|---|
| Layout `grails-app/{controllers,services,taglib,views,i18n,conf,init}` | ✅ | Configurado no `build.gradle` |
| Descoberta por sufixo (`*Controller`, `*Service`, `*TagLib`, `UrlMappings`, `BootStrap`) | ✅ | No pacote da classe `Application` |
| Layout `grails-app/` | ✅ | Também `grox-app/` (detectado) ou outro nome com `grox { appDir }` (extensão Grox) |
| Autocomplete no IDE (o plugin Grails do IntelliJ) | 🟡 | Descritores GDSL nos jars: GORM tipado e dynamic finders nas domains, a API de controllers/services/TagLibs/jobs e dos `@Handler`. `GormEntity<D>` genérica para `implements` explícito. Finders combinados (`And`/`Or`) não aparecem |
| `grails-app/domain` | ✅ | GORM próprio sobre Hibernate 7.4 |
| `application.yml` + `environments`, `application.groovy` e `runtime.groovy` (`ConfigSlurper`, mesclados ao yml) | ✅ | |
| `spring.config.import` (`classpath:`, `file:`, `optional:`; `.yml` e `.groovy`; string com vírgulas ou lista) | ✅ | O importado vence quem o importou, como no Spring Boot. Sem `configtree:`, curingas nem perfis do Spring |
| Perfil `grox` (`application-grox.yml`/`.groovy`) | ✅ (extensão Grox) | Sempre ativo no Grox, nunca no Grails; vence os demais arquivos. Outros perfis do Spring (`spring.profiles.active`) ❌ |
| Build paralelo dentro do repositório Grails (`grox { source(dir) }`, `patches`) | ✅ (extensão Grox) | Plugin Gradle: compila o código original sem cópia, com overrides no projeto e patches em `build/grox-patched` |
| `grails.util.Environment` | ✅ | `current`, `executeForCurrentEnvironment`; `environments {}` no BootStrap |
| Plugins, profiles, `grails` CLI | ❌ | O plugin Gradle `org.grox.app` cobre o layout e o build. Artefatos compartilhados (o papel de um plugin do Grails): biblioteca `org.grox.lib` |
| Scaffolding dinâmico (`static scaffold = Livro`) e tags `f:` do plugin fields | 🟡 | Actions do `RestfulController` e views geradas dos templates (`src/main/templates/scaffolding/`). `f:field` com `label`, com corpo (o widget) e sem `bean` (só rótulo e corpo), como o plugin. Geração de código (`generate-all`), `scaffold = true` e os templates `_fields/` (`_wrapper`, `_widget`) ❌: ficam no HTML padrão do plugin |
| Artefatos fora do pacote da aplicação; `messages.properties` de plugins mesclados | ✅ | Pelo índice `META-INF/grox/packages` gerado pelos plugins Gradle |
| Actuator (health, info, metrics, prometheus) | ✅ | Formato próprio (não é o do Micrometer); inclui JVM, pool de conexões e jobs; porta própria em `grox.management.port` (no Spring Boot, `management.server.port`) |
| Progresso da subida do Grails 8.1 (`grails-startup-progress`: página, `/__grails/startup`, `grails.startup.progress.*`, `grails.boot.StartupTask`, `-Pgrails.startup.progress.*` no `run`) | ✅ | No `grox-core`, sem dependência. A página é servida pelo próprio Netty (sem troca de servidor); acompanha só a primeira subida, não as recargas. Sem o Actuator `startup` do Spring Boot nem bean a bean (o Grox mostra fases e módulos) |
| Plugin console (`/console`) | ✅ | Editor próprio com realce de sintaxe Groovy e recuo (Tab/Shift+Tab no bloco), sem CodeMirror; histórico no navegador, rollback opcional. Arquivos salvos no servidor ❌. Ativado por `grox.console.enabled` ou `grails.plugin.console.enabled`. Extensão Grox: segundo fator TOTP obrigatório em production (`grox.console.twoFactor.*`) |
| Plugin quartz (jobs em `grails-app/jobs`) | ✅ | `static triggers` com `cron` (formato do Quartz, sem `L`/`W`/`#`) e `simple`, `static concurrent`; jobs como beans (nome completo da classe) e `getArtefacts(JobArtefactHandler.TYPE)` com `GrailsJobClass`. Trigger `custom`, `JobExecutionContext`, `quartzScheduler` e clustering ❌ |
| Plugin audit-logging (`Auditable`, `grails.plugin.auditLog.*`, `auditRequestResolver`, `AuditLogContext`, gravação depois do commit, `asyncWrite`) | ✅ | `Stampable` compila, mas não grava `createdBy`/`lastUpdatedBy`. Vários datasources ❌ |
| Plugin redis (`redisService`: `withRedis`, `memoize*`, `memoizeObject`, `withPipeline`, `withTransaction`, conexões e sentinel) | ✅ | A app declara o jedis. `memoizeDomainList`/`memoizeDomainObject` e anotações `@Memoize` ❌ |
| Plugin rabbitmq-native (`rabbitMessagePublisher.send`, `rabbitmq.connections/exchanges/queues`, consumers de `grails-app/rabbit-consumers`) | 🟡 | A app declara o amqp-client. Chamadas RPC e confirms ❌ |
| Plugin rendering (`pdfRenderingService.render`, `renderPdf`) | ✅ | Sobre Flying Saucer (a app declara o flying-saucer-pdf). Imagens (GIF/PNG/JPEG) ❌. Recursos do template só do próprio servidor, de `data:` e de `grox.rendering.allowedUrls` |
| Plugin excel-export (`XlsxExporter`, `WebXlsxExporter`) | ✅ | Sobre POI 5 (a app declara `poi-ooxml`). Subconjunto: `putCellValue`, estilos `bold`/`centre`/`thickBorder`/`left`/`right`, `setWorksheetName`, `setResponseHeaders`, `save` |
| `grails-app/conf/spring/resources.groovy` | ✅ | `nome(Classe)`, argumentos de construtor, `{ prop = ...; dep = ref('x') }`. Outros recursos do DSL do Spring ❌ |
| `application.yml` com `${VAR}` / `${VAR:padrão}` | ✅ | Propriedade de sistema, variável de ambiente ou outra chave |
| `grails.boot.GrailsApp`, `Holders`, `grailsApplication.controllerClasses`/`getArtefacts(tipo)` (`GrailsClass[]`)/`config.getProperty('a.b')`, `applicationContext.getBean(Tipo)` | ✅ | |
| Beans `messageSource`, `groovyPageRenderer`, `assetResourceLocator`, `sessionFactory` (`currentSession`), `dataSource` | ✅ | |

## Controllers

| Recurso | | Observação |
|---|---|---|
| Actions como métodos, parâmetros por nome, command objects | ✅ | Actions como propriedades closure (Grails 2) também, sem parâmetros |
| `params` (conversões, aninhado), `request.JSON`, `session`, `flash` | ✅ | `request.json` também (extensão Grox). O `flash` tem `remove`, `clear`, `containsKey` e `isEmpty`, mas não é um `Map` |
| Upload multipart: `request.getFile`, `MultipartFile` (nome do Spring), `g:uploadForm`, binding em `byte[]` | ✅ | Em memória (limite `grox.http.maxContentLength`); streaming para disco ❌ |
| `render` (text, view, template, status, contentType, file, `as JSON`; `text: null` envia `null`, como no Grails) | ✅ | |
| Views em Pug (`.pug`, expressões em Groovy, TagLibs como elementos) e Markdown (`.md` como GSP + commonmark, `<md:render>`) | ✅ | Extensão Grox (`grox-pug`, `grox-markdown`); o Grails não tem |
| `render { }` com closure: HTML pelo `MarkupBuilder` (ajustado para HTML5, com layout e tags em `g.*`), XML com `contentType` XML e JSON com `contentType` JSON | ✅ | Sem `contentType`, é HTML, como no Grails (antes o Grox tratava como JSON) |
| `redirect`, `respond`, `withFormat`, `bindData`, `createLink`, `g.*`, `message` | ✅ | `redirect entidade` vai para o `show` dela. `chain`, `forward` ❌ |
| Constraint `bindable: false` (domain e command objects; `include` explícito vence) | ✅ | Transients e propriedades `def` ainda são vinculados (o Grails não vincula por padrão) |
| `allowedMethods`, `responseFormats`, `defaultAction`, `static layout` | ✅ | |
| Actions assíncronas (`grails.async`: `task`, `tasks`, `Promise`, `then`, `waitAll`...) e retorno de `CompletableFuture`/`Awaitable` | ✅ | `startAsync()` da Servlet API, streaming e SSE ❌ |
| Interceptors (`*Interceptor`: `match`/`matchAll`/`excludes`, `before`/`after`/`afterView`, `order`, `model`/`view`) | ✅ | `beforeInterceptor`/`afterInterceptor` (Grails 2) ❌ |
| Command objects com constraints (`Validateable`) e domain classes como argumento (carregadas por id) | ✅ | Domain com id só recebe o binding em POST/PUT/PATCH; sem id, `null` em GET (como o `initializeCommandObject` do Grails) |
| `instancia.properties`: leitura como `Map` e cópia com `new Livro(livro.properties)` | ✅ | |
| Números no binding pelo locale da requisição (`1.234,56`) | ✅ | `99.90` em pt-BR é `99.90`, e não `9990` |
| Erros de conversão no binding (`typeMismatch`) | ✅ | Parâmetros simples de action (`show(Long id)`) com valor inválido viram `null` sem erro |
| Namespaces de controller | ❌ | |
| `@grails.gorm.annotation.Entity` (domain class fora de `grails-app/domain`) | ✅ | Para apps sem o layout Grails (`grox-dsl`) |
| `BootStrap` sem o módulo Grails (`grox-dsl`) | ✅ | Classe `BootStrap` no pacote da app (com `environments {}`) ou `bootstrap { init { } destroy { } }` da DSL de projeto |
| Interceptors sem o módulo Grails (`grox-dsl`) | 🟡 | `before`/`after`/`error` na DSL de rotas (por escopo e padrão de caminho) e `@Before`/`@After`/`@OnError` nos `@Handler` (extensão Grox); classes `*Interceptor` ❌ |
| `resources.groovy` com `nome = instancia` | ✅ | Extensão do Grox; o BeanBuilder do Spring não tem |

## UrlMappings

| Recurso | | Observação |
|---|---|---|
| Mapeamentos nomeados (`name cliente: "/cliente/$action/$id?"`) e links com `mapping: 'cliente'` | ✅ | O link não depende do controller corrente |
| Variáveis, opcionais, `(.$format)?`, `**`, `$path**` | ✅ | |
| `constraints { x(matches:) }`, params extras, `action = [GET:, POST:]` | ✅ | Outras constraints ❌ |
| Verbos (`get`, `post`, ...), `method:`, `group`, `redirect:`, `view:` | ✅ | Outro verbo dá 405 só se o mapeamento levaria a um destino; 404 se nenhum leva a um controller e action existentes |
| `resources:` | ✅ | `resource:` (singular), aninhamento ❌ |
| Códigos de erro (`"404"`, `"500"`) | ✅ | `exception:` ❌ |
| `uri:` | ❌ | |

## Services

| Recurso | | Observação |
|---|---|---|
| Singleton com injeção por nome (`def x` / tipado) | ✅ | |
| Aviso de dependência sem bean (`grox.di.check`) | ✅ | Extensão Grox. Em development; `fail` derruba a subida |
| `static actor = true` (extensão Grox) | ✅ | |
| `@Transactional`, `@ReadOnly` (`grails.gorm.transactions`) | ✅ | Por proxy (chamadas externas). `static transactional` ❌. `readOnly`: `FlushMode.MANUAL` e entidades somente leitura. Participante que falha marca a transação inteira (`UnexpectedRollbackException`), como no Spring |
| Escopos (`static scope`) | ❌ | |

## Views, GSP e TagLibs

| Recurso | | Observação |
|---|---|---|
| `${}`, `<% %>`, `<%= %>`, `<%@ page import contentType %>`, comentários | ✅ | Codificação HTML por padrão |
| `g:if/elseif/else/unless/while/each/set` | ✅ | `g:collect`, `g:findAll`, `g:grep` ❌ |
| Links, formulários, `render`, layout, `message`, `formatDate/Number`, `join` | ✅ | Lista completa no [guia](guia.md#tags-g-nativas) |
| `g:paginate`, `g:sortableColumn`, `g:uploadForm` | ✅ | |
| `g:remoteLink`, `g:javascript`, `g:img` | ❌ | |
| `g:hasErrors`, `g:eachError`, `g:renderErrors`, `g:fieldValue`, `g:message error=` | ✅ | |
| TagLibs da aplicação, `namespace`, `returnObjectForTags`, `body(args)`; tags como closure ou como método (`def tag(Map attrs, Closure body)`, Grails 3+); namespace como propriedade no controller e na TagLib (`auth.isAdmin()`); tag em closure que chama outra da mesma TagLib recebe a saída dela | ✅ | `defaultEncodeAs`, `encodeAsForTags` ❌ |
| Layouts SiteMesh (meta, convenção, `pageProperty`, `<content tag>`, `applyLayout`) | ✅ | SiteMesh 3 em vez do 2 do Grails. `<sitemesh:write>` também funciona |
| Codecs `encodeAsHTML/URL/JSON/JavaScript/Raw`, `encodeAsMD5/SHA1/SHA256` (e `...Bytes`), `encodeAsBase64/Hex` | ✅ | Configuração de codec padrão ❌. Como no Grails, o que `encodeAsHTML/JavaScript/URL` devolveu não é codificado de novo pelo `${}` nem pelas tags (registro por requisição) |
| Asset pipeline: `grails-app/assets`, `require`/`require_tree`/`require_self`, `url()` e `@import` no CSS, digest e manifest no build, tags `asset:javascript/stylesheet/image/link/assetPath/assetPathExists` | ✅ | Implementação própria: o asset-pipeline-core 5.0.9 não roda no Groovy 6 e a 5.2.0-RC exige o GraalVM. Sem Babel/ES6, SASS, LESS, minificação, gzip nem modo "bundle=false" |
| Pré-compilação das GSPs no build | ✅ | Plugin `org.grox.app` (`compileGsp`). Em desenvolvimento, compilação sob demanda com reload |
| Proxies lazy do Hibernate gerados no build | ✅ (extensão Grox) | Opcional: `grox { precompileProxies = true }` (`compileProxies`) |
| Recarga de controllers, services e domain classes no `run` | ✅ | Com classloaders por geração, sem spring-loaded nem devtools. Recarga leve para artefatos e completa para domain e `src/` (ver guia). Também acompanha as bibliotecas `org.grox.lib` do mesmo build (no Grails, plugins locais com `grails { plugins { implementation project(...) } }`) |

## Dados

| Recurso | | Observação |
|---|---|---|
| Domain classes, `save`/`delete`/`get`/`list`/`count`, dynamic finders (inclusive os booleanos: `findAllAtivo()`, `findAtivoByNome`), `findWhere`, HQL | ✅ | Os argumentos são convertidos para o tipo da propriedade nos dois sentidos, como no GORM: `'42'` numa `Integer` e `true`, número ou enum numa `String` (`findAllByEnabled(true)` procura `'true'`) |
| `constraints` (todas as nativas do Grails, `validator`, `unique` com escopo), `errors` | ✅ | `creditCard`, `scale`, `notEqual`, `shared`/`importFrom` ❌ |
| `hasMany`, `belongsTo`, `mappedBy`, `transients`, `addTo`/`removeFrom`, cascata | ✅ | many-to-many ✅: dono é o lado de quem o outro faz `belongsTo`, tabela `dono_propriedade`, colunas `dono_id`/`alvo_id`. `hasOne` ✅ (ver a seção do app C); `embedded` e herança ✅ (abaixo); coleções de tipos básicos ❌ |
| `static mapping` (table, version, sort, id generator, column/length/sqlType, autoTimestamp) | ✅ | Também a ordem de uma coleção (`parcelas sort: 'vencimento', order: 'desc'`). Índices, cache, lazy/eager por propriedade ❌ |
| `withTransaction`, `withTransaction(Map)` (`propagationBehavior`, `readOnly`), `withNewTransaction`, `withSession`, `withNewSession` | ✅ | |
| `session.createSQLQuery(sql)` (Hibernate 5) | ✅ | Sinônimo de `createNativeQuery`: `setParameter`, `list()`, `uniqueResult()`, `executeUpdate()`; `addScalar`/`setResultTransformer` ❌ |
| Eventos `beforeInsert`/`beforeUpdate`/`beforeDelete`/`beforeValidate`, `afterInsert`/`afterUpdate`/`afterDelete`/`afterLoad`, `dateCreated`/`lastUpdated` | ✅ | `before*` e `Pre*` também no flush de alterações sem `save()`; o `save()` de uma entidade sem alterações não dispara `beforeUpdate` nem muda o `lastUpdated`. Consultas dentro dos eventos do flush não fazem auto flush, como no GORM. `onLoad` ❌ |
| Listeners `@Listener(Dominio)` com `PreInsertEvent`, `PreUpdateEvent`, `PreDeleteEvent` e `Post*` (em beans do `resources.groovy` e services); subclasses de `AbstractPersistenceEventListener` (bean `hibernateDatastore`) | ✅ | Disparados pelo `save()`/`delete()` do Grox; alterações só por flush automático não disparam `PreUpdate` |
| `isDirty()`, `isDirty('p')`, `getPersistentValue`, `getDirtyPropertyNames`, `merge`, `attach` | ✅ | Instância destacada ou nova conta como alterada. O `save()` devolve a versão gravada à instância destacada |
| GORM Data Services (`@Service(Dominio) interface XService`) | ✅ | Por convenção: `get`, `read`, `list`, `count`, `save` (com `failOnError`), `delete`, `find*`/`findAll*`/`count*`. Classes abstratas ❌ |
| `grails.gorm.DetachedCriteria` (`new DetachedCriteria(D).distinct('id').list()`) | ✅ | |
| `load(id)` devolve proxy lazy | 🟡 | Só em entidades alvo de many-to-one (`grox.data.proxies: auto`); nas demais, carrega na hora. `grox.data.proxies: all` restaura o comportamento do GORM |
| `static mapping`: `formula`, `sqlType`, `type: 'text'`, `column`, `version false`; `static indexes` | ✅ | `static indexes` e `fetchMode` são ignorados |
| `id composite: ['role', 'user']` (ex.: `UserRole` do spring-security) | ✅ | Sem classe de id: a entidade é a chave. `save()` insere ou mescla conforme a existência (ou `insert: true`), e `ident()` devolve a instância. `idEq` ❌ |
| Nomes de tabela e coluna do GORM (snake_case), inclusive com palavras reservadas (`User` → `` `user` ``, `userCriado` → `user_criado_id`), com a regra do `ImprovedNamingStrategy`: dígito e sigla não separam (`valor10Meses` → `valor10meses_id`, `codigoERP` → `codigoerp`) | ✅ | |
| `dbCreate: update` | 🟡 | Por padrão só adiciona (`grox.schema.update: safe`), como o GORM sobre Hibernate 5. O Hibernate 7 puro também altera colunas existentes |
| `dataSource.properties` com chaves de outro pool (`jmxEnabled`, `maxActive`, `maxIdle`...) | ✅ | Ignoradas como no `RelaxedDataBinder` do Grails (aviso no log); as do HikariCP valem com nome relaxado e conversão de tipo |
| `where { }` / `whereAny` / `find { }` / `findAll { }` (AST), `DetachedCriteria` (list, find, count, exists, deleteAll, updateAll, sort, max, encadeamento), caminhos de associação com vários níveis (`livro.autor.nome`), conferidos nível a nível na compilação | ✅ | Funções (`year(data)`), subqueries, `property.size()` ❌ (erro de compilação) |
| `createCriteria()` / `withCriteria` (restrições, and/or/not, associações, order, paginação, projeções) | ✅ | `createAlias` ✅, projeções fora de `projections {}` ✅ (como no GORM), associação dentro de `projections {}` ✅, `gte`/`lte` ✅, `sqlRestriction` (com `{alias}.coluna` e `?`) ✅, `fetchMode` JOIN em associações "um" ✅, `list(params) { }` com `totalCount` mesmo sem `max` ✅, `eq('x', null)` não traz nada (use `isNull`) ✅. `scroll` ❌ |
| `PagedResultList` (`totalCount`) em `list(max: n)`, `createCriteria().list(max: n) { }` e `where { }.list(max: n)` | ✅ | Como no GORM: só com `max` nos parâmetros; o `count` roda na primeira leitura de `totalCount` |
| Named queries | ❌ | |
| Multi-datasource, MongoDB e outros datastores | ❌ | |
| JSON (`as JSON`, `JSON.parse`, `respond`) | ✅ | Marshallers customizados ❌. Como no Grails, `render x as JSON` fecha o writer: um segundo render na mesma resposta é descartado |
| XML (`as XML`) | ❌ | |

## Sessão

| Recurso | | Observação |
|---|---|---|
| Sessão em memória e no Redis (`grox.session.store`) | ✅ | Gravação diferencial, TTL, troca de id no login. Sem `grox.session`, lê as chaves do Spring Session (`spring.session.redis`, `spring.data.redis`, `server.servlet.session`) |
| Atributos não serializáveis no Redis | ❌ | Erro claro ao gravar |
| Outros stores (JDBC, Hazelcast) | ❌ | Implemente `org.grox.session.SessionRepository` |

## Segurança (spring-security-core / spring-security-rest)

| Recurso | | Observação |
|---|---|---|
| `interceptUrlMap` e `controllerAnnotations.staticRules` (no yml ou no `application.groovy`), `rejectIfNoRule`, expressões de acesso, `httpMethod` | ✅ | As `staticRules` valem depois do `interceptUrlMap`, sem o `securityConfigType` |
| `@Secured` em controller e action (String/lista, `httpMethod`) | ✅ | `@Secured(closure = {...})` ❌. Tem precedência sobre as regras (no plugin, os modos são exclusivos) |
| Form login, logout POST, URL salva, página `login/auth.gsp`, mensagens `springSecurity.*` | ✅ | `LoginController` do plugin ❌: a página é do framework ou da app |
| User/Role/UserRole (GORM), `userLookup.*`, `authority.*`, bcrypt | ✅ | Hierarquia de roles, grupos (`useRoleGroups`), ACL ❌ |
| `password.algorithm` (`bcrypt`, `SHA-256`, `SHA-512`, `SHA-1`, `MD5`), `password.hash.iterations`, `encodeHashAsBase64`, prefixos `{bcrypt}`/`{SHA-256}`/`{noop}` | ✅ | Formato do `DelegatingPasswordEncoder`: Grails e Grox leem o mesmo banco. pbkdf2, scrypt, argon2 ❌ |
| `userDetailsService` no estilo Spring (`UserDetailsService`, `GrailsUserDetailsService`, `GrailsUser`, `User`, `SimpleGrantedAuthority`, `UsernameNotFoundException`, `NoStackUsernameNotFoundException`), inclusive do `resources.groovy` | ✅ | |
| `springSecurityService` (`currentUser`, `principal`, `loggedIn`, `encodePassword`, `reauthenticate`); `principal` sem login é `'anonymousUser'` | ✅ | `authentication` sem login é null (no Spring, um `AnonymousAuthenticationToken`) |
| Tags `sec:` (`ifLoggedIn`, `ifAnyGranted`, `access`, `username`, `loggedInUserInfo`...) | ✅ | `sec:link` ❌ |
| HTTP Basic | ✅ | Digest ❌ |
| spring-security-rest: `/api/login`, JWT HS256, `Bearer`, `refresh_token` + `/oauth/access_token`, `/api/logout` com revogação (memória/Redis) | ✅ | Login recusado: JSON com `message` traduzida e `code` (extensão Grox); `/api/validate`, JWE/RSA ❌ |
| spring-security-rest: tokens em GORM (`useGorm`, `tokenDomainClassName`) e cabeçalho próprio (`useBearerToken: false`, `headerName`, como `X-Auth-Token`) | ✅ | Refresh só com JWT, como no plugin. Tokens gravados sem hash, como no plugin, para os já emitidos pelo Grails no mesmo banco continuarem valendo. Parâmetro `access_token` no corpo do formulário ❌ |
| `filterChain.chainMap` com `filters: 'none'` (sem segurança nem sessão) | ✅ | Assets sempre sem segurança, como no Grails |
| `filterChain.chainMap` com listas de filtros (`JOINED_FILTERS,-x`), primeira entrada que casa | ✅ | Interpretados: sessão, token REST, Basic, anônimo, autorização e tradução de exceção (ver o guia). `rememberMe`, `logoutFilter` e `authenticationProcessingFilter` não mudam nada |
| Bloqueio de login por senhas erradas (limite e prazo configuráveis, Redis, bean `loginThrottle` para listar e liberar), cabeçalhos de segurança, `Secure` no cookie, allowlist na sessão do Redis | ✅ | Extensões Grox (o Grails não faz por padrão); ver `docs/guia.md` |
| CSRF (token de sessão, `<g:form>` automático) | ✅ | Extensão Grox: o plugin do Grails não liga CSRF por padrão. Sem sessão, o token vai no cookie `GROX-CSRF` (*double submit*): páginas públicas com formulário não criam sessão, como no Grails |
| Remember-me, switch user, OAuth2/OIDC, LDAP | ❌ | LDAP é possível via `UserDetailsService` próprio |

## Multi-tenancy (GORM)

| Recurso | | Observação |
|---|---|---|
| `MultiTenant<T>`, modo DISCRIMINATOR, `mapping { tenantId name: 'x' }` | ✅ | Filtro nativo do Hibernate em todas as consultas e no `get`; associações para-um não são filtradas, como no GORM |
| `Tenants.currentId/withId/withCurrent/withoutId`, `withTenant`; também com o datastore (instância ou classe) no primeiro argumento | ✅ | `eachTenant` ❌ |
| `Tenants.withId` com outro tenant numa action: as entidades do bloco continuam com lazy loading na view | ✅ | A sessão do outro tenant fica aberta até o fim da requisição (no Grails, o filtro de tenant é por consulta e a sessão é a do open session in view) |
| `@CurrentTenant`, `@WithoutTenant`, `@Tenant` em services | ✅ | Via proxy (chamadas externas) |
| `TenantResolver`, `FixedTenantResolver`, `SystemPropertyTenantResolver`, `SessionTenantResolver` | ✅ | `SubDomainTenantResolver`, `HttpHeaderTenantResolver`, `CookieTenantResolver` ❌ (fáceis de implementar) |
| Tenant do usuário logado (`UserTenantResolver`) | ✅ | Extensão Grox |
| Modos DATABASE e SCHEMA | ❌ | |

## Grails 8.1 (2026-12-20)

O que o Grails 8.1.0 mudou e como fica no Grox:

| Mudança do 8.1 | | No Grox |
|---|---|---|
| Página de progresso e relatório da subida | ✅ | Ver a linha em "Estrutura e convenções" e o [guia](guia.md#progresso-da-subida-grailsstartupprogress) |
| `grails.gorm.leftJoinAssociationSort` ligado por padrão (ordenar por `autor.nome` mantém os livros sem autor) | ✅ | O Grox sempre fez a ordenação por associação com `left join`. A chave para voltar ao 8.0 (`false`) não existe: o Grails 9 a remove |
| Binding de objeto aninhado pela lista branca da classe dele (8.0.2) | ✅ | Mapa aninhado de domain class (`{"item": {"id": 5, "name": "x"}}`, `item.name` nos params, `hasMany` com mapas) vinculado na entidade pela lista branca da classe dela; `include`/`exclude` com caminho (`item.name`, `item.*`). Até 2026-12 o Grox só resolvia o `id` |
| Action que devolve um `Publisher` responde em Server-Sent Events | ❌ | Pendente (streaming e SSE, no roadmap) |
| Plugin `grails-spring-ai` | ❌ | Fora do escopo |
| Linha certa nos erros de GSP (comentários, expressões de várias linhas) | 🟡 | O motor de GSP do Grox é próprio e já informa a linha; os casos corrigidos no 8.1 estão no roadmap para conferir |
| Action invocada por um `MethodHandle` em todos os ambientes (a exceção da action sai sem `InvocationTargetException`) | ✅ | O Grox invoca por `Method.invoke` e desembrulha a `InvocationTargetException`: a action lança a própria exceção, como no 8.1. Trocar por `MethodHandle` está no roadmap como otimização |

## Diferenças intencionais

- **Concorrência por atores:** actions rodam dentro de atores (virtual threads). Em modo `pool`, cada ator tem sua instância do controller, então campos de instância não são compartilhados entre atores (no Grails o controller é singleton por padrão).
- **Services-ator:** `static actor = true` não existe no Grails.
- **Sessão Hibernate:** uma por action, incluindo a view, e propagada aos services-ator. Alterações em entidades sem `save()` e fora de transação não são gravadas no fim da requisição.
- **Sem container de Servlet:** `request`, `response` e `session` são objetos próprios que implementam as interfaces completas do jar oficial `jakarta.servlet-api` (6.1), então bibliotecas que recebem `HttpServletRequest` funcionam. Parâmetros, cabeçalhos (inclusive `getDateHeader`/`getIntHeader`), locale pelo `Accept-Language`, corpo (`inputStream`/`reader`), cookies, atributos e sessão funcionam; o que depende de container (`getServletContext`, `startAsync`, `getRequestDispatcher`, `getParts`, `login`/`logout`/`authenticate`, `upgrade`) lança `UnsupportedOperationException`, `getUserPrincipal` e `getRemoteUser` devolvem o usuário autenticado pela segurança do Grox, e `isUserInRole` é sempre `false` (use o `springSecurityService` ou `SpringSecurityUtils.ifAllGranted`). O `servletContext` do BootStrap é `null`.

## Adicionado pelo piloto de migração

Na web e nas views, estes itens entraram:

| Recurso | Status | Observações |
|---|---|---|
| `render(status: NOT_FOUND)` com `org.springframework.http.HttpStatus` | ✅ | |
| `render(404)`, `render(obj)` | ✅ | Escreve o texto do objeto |
| `render(status:, contentType: 'application/json') { campo = valor; bloco { ... } }` | ✅ | Estilo JSONBuilder do Grails |
| `respond x` com `grails.scaffolding.templates.domainSuffix` | ✅ | `usuarioInstance`, `usuarioInstanceList`; `respond x.errors, view:` põe o objeto validado (`usuarioInstance`) no modelo |
| `request.withFormat`, `request.getRequestURL()`, `request.reader`, `request.exception` | ✅ | `request.withFormat` e `request.format` usam o Content-Type da requisição (`form`, `multipartForm`, `json`), como no Grails; sem corpo, vale o primeiro bloco |
| `createLink`/`g:form` com `resource: instancia` ou `url: [resource: x, action: 'update']` | ✅ | Controller pelo nome da classe e id da instância (`/cedente/update/1`) |
| `g:form` com `resource` e sem `action` | ✅ | A action vem do método, como no Grails: `POST` → `save`, `PUT` → `update`, `PATCH` → `patch`, `DELETE` → `delete` |
| `g:form useToken="true"` e `withForm { }.invalidToken { }` | ✅ | Token de uso único na sessão (até 100 formulários pendentes). `withForm` com argumentos de redirecionamento ❌ |
| `g:form` com `name`: o `name` vale também como `id` do `<form>` (o atributo `id` é o do link) | ✅ | Como o `outputAttributes` do Grails; permite `document.getElementById(name)` |
| `request.JSON` e `JSON.parse` devolvem `JSONObject`/`JSONArray` | ✅ | São `Map`/`List`; `opt*`/`get*` do org.json (`optInt`, `optLong`, `optDouble`, `optBoolean`, `optString`, `optJSONObject`, `getInt`...), com `JSONException` |
| `grails.rest.RestfulController` | ✅ | Formulários com flash e redirect, 422 com a view nos erros, ganchos `*Resource`. Sem `patch`, `Location` só no `save` |
| `@BindingFormat('dd/MM/yyyy')` | ✅ | Date, java.time e números |
| `grails.databinding.dateFormats` | ✅ | Formatos de `Date` tentados na ordem, antes dos padrões ISO do Grox |
| Template GSP enxerga o modelo da página que o renderizou | ✅ | Como no Grails |
| `<content tag="include.bottom">` (nome com ponto) e `pageProperty(name: 'page.include.bottom')` | ✅ | |
| Atributo literal de lista ou mapa avaliado (`noSelection="['':'-']"`, `params="[a: 1]"`) | ✅ | |
| `<g:if env="development">`, `${assetPath(...)}` e outras tags sem prefixo de namespace único | ✅ | |
| `attrs.int('x')`, `attrs.boolean('y')` nas taglibs | ✅ | |
| `grailsAttributes` em controllers e taglibs | 🟡 | `messageSource`, `applicationContext`, `grailsApplication`, `getApplicationUri`/`getControllerUri`/`getControllerActionUri(request)`, `getFlashScope(request)`. O context path é sempre a raiz |
| `g:actionSubmit`, `g:datePicker` (com binding `nome_day/_month/_year`), `g:formatBoolean`, `g:renderException`, `asset:script`, `asset:deferredScripts` | ✅ | |
| `require` de asset inexistente | ✅ | Só aviso, como no asset-pipeline |
| Tag GSP sem `>` antes do próximo `<` | 🟡 | Aceita com aviso (o Grails aceita em silêncio) |
| `LoginController` do plugin (`/login`, `/login/index`, `/login/authfail`, `flash.message` na falha) | ✅ | Embutido quando a app não tem o seu |
| `params.controller`/`params.action` (e `controllerName`/`actionName`) na página de login embutida | ✅ | `login`/`auth`, como no controller do plugin (achado no app B) |
| `LogoutController` do plugin (`/logout`, `/logout/index` → `filterProcessesUrl`; 405 a GET com `postOnly`) | ✅ | Embutido quando a app não tem o seu (achado no app B) |
| CSRF | 🟡 | O Grox ativa por padrão e o spring-security-core não. Use `<g:form>` ou `grails.plugin.springsecurity.csrf.enabled: false` |

## Adicionado pelos candidatos (app B)

| Recurso | Status | Observações |
|---|---|---|
| `@GrailsCompileStatic`, `@GrailsTypeChecked` | ✅ | Compilação estática (ou só a verificação), com finders, criteria, `addTo*`, DSLs da domain e namespaces de TagLib liberados. Tag chamada sem namespace (`minhaTag(...)`) não compila: use `g.minhaTag(...)` |
| Descritores `*GrailsPlugin` (`doWithSpring`, `doWithApplicationContext`, `onShutdown`) e `Application.doWithSpring()` | ✅ | Metadados do plugin ignorados; `doWithWebDescriptor` ❌ |
| DSL de beans: `{ bean -> bean.autowire = true }`, `ref()` a bean declarado depois | ✅ | Em propriedades; no construtor o bean precisa vir antes |
| `@PostConstruct` em services e beans | ✅ | |
| `@Value('${chave:padrão}')` em campos de services e beans | ✅ | Da configuração, convertido ao tipo do campo; SpEL (`#{...}`) ❌ |
| Bean interno no DSL de beans (`prop = bean(Tipo) { ... }`) | ✅ | |
| Filtros de servlet: `FilterRegistrationBean` (`filter`, `urlPatterns`, `order`, `enabled`), `OncePerRequestFilter` | ✅ | Em volta das actions e views; estáticos e continuações assíncronas não passam por eles |
| API de transação do Spring: `@Transactional(propagation)`, `PlatformTransactionManager`, `TransactionAspectSupport.currentTransactionStatus()`, `TransactionSynchronizationManager.registerSynchronization` (`afterCommit` etc.) | ✅ | Uso programático só REQUIRED/SUPPORTS/MANDATORY; `isolation`/`timeout` sem efeito |
| `@NotTransactional`, `TransactionSynchronizationManager.getResource(sessionFactory)` (`SessionHolder`), `ConnectionSource.DEFAULT`, `ConnectionHolder` | ✅ | |
| Bean `dataSource` na transação corrente (`TransactionAwareDataSourceProxy`): `new Sql(dataSource)` usa a conexão da transação da sessão | ✅ | Sem transação, uma conexão do pool |
| `CurrentTenantHolder.withoutTenant`/`withTenant`/`get` (API interna do GORM) | ✅ | Equivalem a `Tenants.withoutId`/`withId`/`currentId` |
| `PasswordEncoder` do Spring Security (`DelegatingPasswordEncoder`, `BCryptPasswordEncoder`, `MessageDigestPasswordEncoder`), `UserDetailsPasswordService` (upgrade do hash no login), `DaoAuthenticationProvider`/`ProviderManager` como configuração | ✅ | pbkdf2, scrypt, argon2 ❌ |
| Modelo de mapeamento do GORM (`PersistentEntity`, `PersistentProperty`, `OneToMany`, `ManyToOne`, `ManyToMany`), `HibernateDatastore.mappingContext`, `GrailsHibernateUtil.unwrapIfProxy` | 🟡 | Somente leitura; one-to-one aparece como `ManyToOne` |
| `PropertyEditorRegistrar`, `CustomDateEditor`, `StructuredDateEditor` | ✅ | Editor por tipo (o caminho da propriedade é ignorado) |
| `params` com chave GString (`params["itens[${i}].id"] = x`), `params.int` de um número já convertido e grupos com Map no `params.each` | ✅ | Os grupos só aparecem no `each`; `keySet()`, `collect` e `findAll` veem cada parâmetro uma vez |
| Binding de campos indexados (`itens[0].nome`), em `hasMany` e em `List<X>` de command objects | ✅ | Índice até 255 |
| `read(id)` somente leitura até o `save()` | ✅ | |
| `hibernate.flush.mode: AUTO` (flush da sessão no fim da action, sem `save()`) | ✅ | Sem a configuração, só `save()` e transações gravam. Com `allow_update_outside_transaction: true`, em autocommit |
| `GrailsParameterMap`, `grails.util.Holder`, `SessionLocaleResolver`, `SecurityRequestHolder` | ✅ | |
| GPars: `GParsPool.withPool { collectParallel/eachParallel/findAllParallel }`, `DefaultPGroup.task` | 🟡 | Sobre o `groovy.concurrent` do Groovy 6 (`ParallelScope.withPool` e as extensões `*Parallel` nativas; o jar do GPars não roda no Groovy 6). Atores e dataflow do GPars ❌: use os do `groovy.concurrent` |
| Actions como propriedades closure (`def list = { }`) | ✅ | Sem parâmetros |
| `config.chaveInexistente.x` null-safe (`NullSafeNavigator`) | ✅ | |
| HQL com `?0` (base zero) ou `?` | ✅ | Renumerados para `?1...` (o Hibernate 7 do Grails 8 recusa); parâmetro solto (`executeQuery(hql, id)`) ou array também valem; `GString` vira `String` nos parâmetros, finders, criteria e `where` (o Hibernate 7 recusa) |
| hasMany unidirecional (e auto-referente) com a tabela de junção do GORM (`book_author`, `book_authors_id`, `author_id`) | ✅ | Tabela de junção com o nome de uma entidade: aviso; ao gerar o schema, renomeada |
| Mensagem inexistente em `messageSource.getMessage(code, args, null, locale)` | ✅ | `null`, como no Spring (o `g:message` devolve o código) |
| `@Transactional(rollbackFor/noRollbackFor/timeout/...)` | 🟡 | Atributos aceitos, ainda sem efeito |
| `org.springframework.validation.Errors`, `FieldError`, `ObjectError` | ✅ | Os erros de validação do Grox os implementam/estendem |
| `hasMany` de valores simples (`hasMany = [tags: String]`) | ✅ | Tabelas e colunas com os nomes do GORM (enum: a coluna leva só o nome do enum) |
| Namespace de TagLib como propriedade (`auth.isAdmin()`) em controllers e TagLibs | ✅ | |
| TagLib da aplicação como bean (`getBean('pacote.MinhaTagLib')`) | ✅ | As nativas do Grails (`org.grails.plugins.web.taglib.*`) não |
| Finders booleanos (`findAllEnabled()`, `findNotEnabled()`, `findEnabledByNome`) | ✅ | |
| Vírgula entre atributos de tag GSP | 🟡 | Tolerada com aviso |
| `assetPath`/`assetPathExists` no namespace `g` | ✅ | Como no asset-pipeline |

## Adicionado pelos candidatos (app C)

| Recurso | Status | Observações |
|---|---|---|
| Artefatos no pacote padrão (`UrlMappings`, `LoginController` sem `package`) | ✅ | Indexados pelo plugin Gradle (`class:` em `META-INF/grox/packages`) |
| Herança de domain classes | ✅ | Tabela única com a coluna `class` (nome da classe, ou `discriminator`), como no GORM, ou uma tabela por subclasse (`tablePerHierarchy false`). Consultas polimórficas pela raiz; cada subclasse com a própria API estática (a AST reaplica o trait). Classe abstrata em `grails-app/domain` é entidade (marca `@AbstractEntity`); classe base em `src` vira `<mapped-superclass>` (antes, um campo declarado nela falhava na subida). `tablePerConcreteClass` ❌ |
| `saveAll(a, b)`, `saveAll(lista)`, `Dominio.gormPersistentEntity`, `table name: 'x'` | ✅ | `saveAll` devolve os ids (`null` para a que não passou na validação). De `table` com Map, só o `name` |
| `embedded` (componente nas colunas do dono) | ✅ | Colunas `endereco_rua` (GORM); a classe do componente em `grails-app/domain` não vira entidade. Consulta pelo caminho, binding, JSON e scaffold (`fieldset`). Constraints do componente validadas no dono (campo `endereco.rua`; propriedades opcionais por padrão). Limites: um nível, só tipos simples |
| `hasOne` (one-to-one com a FK no filho) | ✅ | Cascade all a partir do dono. Com filho multi-tenant, filho ausente vira `null` (many-to-one por `join-formula`; sem orphan removal) |
| One-to-one sem `hasOne` (`Face { Nose nose }`, `Nose { belongsTo = [face: Face] }`) | ✅ | FK no dono (`face.nose_id`); o `belongsTo` do filho é o lado inverso, sem coluna. Com `hasMany` do mesmo tipo no dono ou mais de uma referência, o `belongsTo` fica many-to-one |
| `principal as GrailsUser` (ou `as UserDetails`) | ✅ | Convertido a partir do `GroxUser`, com o id; sem a senha |
| Plugin redis sem `grails.redis` (o app C configura `redis:` fora de `grails`) | ✅ | `redisService` em `localhost:6379`, como o plugin |
| `SessionInformation.expireNow()` (`sessionRegistry.getAllSessions(u, false)*.expireNow()`) | ✅ | Apaga a sessão na hora (no Spring, o `ConcurrentSessionFilter` desloga na próxima requisição) |
| `response.addCookie` com nome ou valor inválido (`;`, espaço, aspas) | ✅ | `IllegalArgumentException`, como a Servlet API |
| Actions closure | ✅ | Só propriedades (`def x = {}`); campo `private` com closure não é action, como no Grails |
| Plugin hibernate-filter: `static hibernateFilters`, `withoutHibernateFilters`, `withoutHibernateFilter`, `withHibernateFilters`, `enable/disableHibernateFilter` | ✅ | `withHibernateFilter(nome) { }` (use `enableHibernateFilter`), `aliasDomain` e filtros em coleções ❌ |
| `first(Map)`/`last(Map)`, opções (`max`, `offset`, `readOnly`...) no mapa de parâmetros do `executeQuery`/`findAll` | ✅ | Separadas dos parâmetros nomeados |
| `offset` negativo | ✅ | Tratado como 0, como no GORM |
| Config aninhada null-safe (`grailsApplication.config.a.b.c` com chave inexistente) | ✅ | |
| spring-security-core para LoginController próprio: `SecurityContextHolder`, `HttpSessionRequestCache`, `WebAttributes`, exceções de conta, `securityConfig`, `authenticationTrustResolver`, `isAjax` | ✅ | |
| `SessionRegistryImpl` (`sessionRegistry`), `ConcurrentSessionControlAuthenticationStrategy` | 🟡 | O registry lê as sessões ativas; a estratégia é só configuração (limite de sessões ❌) |
| Servlet API (jar `jakarta.servlet-api` 6.1): `Cookie`, `request.cookies` (cookies com nome inválido para a Servlet API ficam de fora), `response.addCookie`, `response.headerNames`, `request.parameterMap`, `request.locale`, `response.outputStream`, atributos `javax/jakarta.servlet.error.*`, atributos do request como propriedades (`request.x`) | ✅ | Container (async, dispatcher, partes, login): `UnsupportedOperationException` |
| `MultipartHttpServletRequest`, `g:cookie` | ✅ | |
| Interceptor: `modelAndView` e `throwable` | ✅ | |
| Tags `g:` chamadas como métodos nas actions (`formatDate(...)`) | ✅ | |
| `g:formatDate` com `timeZone`, `locale` e `formatName` | ✅ | Sem formato, vale `default.date.format` |
| `g:formatDate` com `Instant`, `g:formActionSubmit`, `throwTagError` nas TagLibs (`GrailsTagException`) | ✅ | `Instant` sem `timeZone` usa o fuso do sistema |
| Bundles de i18n de plugins com qualquer nome (`META-INF/grails/i18n.properties`) | ✅ | Os plugins Gradle `org.grox.lib`/`org.grox.app` geram o índice |
| excel-export: `fillHeader`, `fillRow`, `add(lista, propriedades)` | ✅ | |
| rendering: `rendering:inlinePng`, `inlineJpeg`, `inlineGif` | ✅ | Data URI no `<img>` |
| `ApplicationListener<E>` em beans e `applicationContext.publishEvent(evento)` | ✅ | Síncrono, filtrado pelo tipo genérico; falha num listener vai para o log |
| `DaoAuthenticationProvider.preAuthenticationChecks` (`UserDetailsChecker`, `DefaultPreAuthenticationChecks`), `ProviderManager.authenticationEventPublisher` (`DefaultAuthenticationEventPublisher`) e os eventos `AuthenticationSuccessEvent`/`AuthenticationFailure...Event` no login com senha | ✅ | `postAuthenticationChecks` ❌ |
| `InteractiveAuthenticationSuccessEvent` no login por formulário, `AnonymousAuthenticationToken`, estratégias de sessão do Spring (`ChangeSessionId...`, `RegisterSession...`, `Composite...`) | 🟡 | O evento é publicado; as estratégias são aceitas como configuração e não são usadas |
| `RestTokenCreationEvent` (spring-security-rest) com `accessToken` (`accessToken`, `refreshToken`, `expiration`, `principal`) | ✅ | Publicado no `POST /api/login` (JWT e GORM), já com o usuário no contexto de segurança |
| Métodos sem `@Transactional` em service com outros métodos transacionais | ✅ | Correção: rodavam no proxy, sem as dependências injetadas |
| Bean `pluginManager` (`GrailsPluginManager.allPlugins`, `hasGrailsPlugin`), `PluginManagerAware` | ✅ | Os descritores `*GrailsPlugin` das bibliotecas |
| `GrailsClass.namespace` (`grailsApplication.controllerClasses*.namespace`) | ✅ | |
| Context classloader da thread = classloader da aplicação nas actions e views | ✅ | Bibliotecas que varrem pacotes (swagger) enxergam as classes recarregáveis |
| JSON Views (`.gson`) | ❌ | Não planejado (o app-c-api não usa; as do perfil rest-api saíram) |
| `org.springframework.security.web.http.SecurityHeaders` | 🟡 | `bearerToken(token)` preenche um mapa de cabeçalhos (no Spring, `HttpHeaders`) |
| Open session in view na página de login e nas views de erro (layout ou TagLib com associação lazy) | ✅ | Achado no app B (`layouts/blog.gsp`) |
| GSP: `g:each var="${x}"`, `in="${lista?}"`, `g:each` aninhado sem `var`, aspas dentro de atributos | ✅ | |
| Métodos de `String` em valores `raw()`/codificados (`SafeHtml`) | ✅ | |
