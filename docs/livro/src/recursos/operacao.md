# Operação: gestão, logs e desligamento

Este capítulo cobre o que importa para rodar a aplicação: os endpoints de gestão (health, info, métricas, Prometheus), o access log, o desligamento gracioso e a subida rápida (JIT no desenvolvimento e AOT cache em produção).

## Endpoints de gestão

No estilo do Spring Boot Actuator, em `grox.management.basePath` (padrão `/actuator`):

| Endpoint | Conteúdo | Acesso |
|---|---|---|
| `/actuator/health` | `{"status": "UP", "checks": {"db": {...}, "redis": {...}}}`. Devolve 503 se algo estiver DOWN, e `OUT_OF_SERVICE` durante o desligamento | público |
| `/actuator/info` | Aplicação, ambiente, versões do Groovy e do Java, horário de início | público |
| `/actuator/metrics` | Requisições ativas e totais, contagem por classe de status, por rota com `count`, `errors`, `avgMs` e `maxMs`, e memória da JVM | `grox.management.metricsAccess` |
| `/actuator/prometheus` | As mesmas métricas no formato de exposição do Prometheus | idem |

```yaml
grox:
  management:
    enabled: true             # padrão
    basePath: /actuator       # padrão
    metricsAccess: [ROLE_ADMIN]   # padrão com segurança ativa
```

- Cada módulo contribui com as suas verificações no `/health`: o GORM com `db`, a sessão no Redis com `redis`.
- Fora de development, o `/health` omite a mensagem da falha (só o status), para não expor detalhes do banco.
- As rotas das métricas são `controller.action` (ou o nome da rota no `grox-dsl`), `static`, `management` e `security`.
- O formato é próprio, não o do Micrometer.
- O acesso às métricas é conferido mesmo em cadeias do `chainMap` sem autorização.

Exemplo de coleta pelo Prometheus:

```yaml
scrape_configs:
  - job_name: app
    metrics_path: /actuator/prometheus
    basic_auth: {username: monitor, password: '...'}   # com useBasicAuth e um usuário ROLE_ADMIN
    static_configs: [{targets: ['app:8080']}]
```

### Porta própria para as métricas

Para o Prometheus ler sem usuário e sem expor as métricas na internet, ponha a gestão em outra porta:

```yaml
grox:
  management:
    port: 9404          # também pela variável GROX_MANAGEMENT_PORT
    # address: 10.0.0.5 # interface, se não for a de server.address
```

- Os quatro endpoints respondem nessa porta **sem autenticação**. Deixe-a só na rede interna: não a publique no Docker nem a aponte no proxy.
- Na porta da aplicação, `/metrics` e `/prometheus` passam a dar 404. O `/health` e o `/info` continuam nas duas.
- As coletas não contam nas métricas de requisições nem aparecem no access log.
- Se a porta estiver ocupada, a aplicação não sobe.

No Docker Swarm, `tasks.<serviço>` devolve o IP de cada réplica, e o Prometheus lê todas:

```yaml
scrape_configs:
  - job_name: app
    metrics_path: /actuator/prometheus
    dns_sd_configs:
      - {names: ['tasks.app'], type: A, port: 9404}
```

### Séries

Séries do `/actuator/prometheus` (as da JVM, do pool e dos jobs são lidas a cada coleta e aparecem também em `extra` no `/metrics`):

| Série | Conteúdo |
|---|---|
| `grox_http_requests_active`, `grox_http_requests_total{status}` | Requisições em andamento e totais por classe de status (`2xx`, `5xx`) |
| `grox_route_requests_total`, `grox_route_errors_total`, `grox_route_seconds_sum`, `grox_route_seconds_max` (`{route}`) | Por rota: quantidade, erros 5xx, tempo somado e máximo desde a subida |
| `grox_jvm_heap_used_bytes`, `_committed_bytes`, `_max_bytes` | Heap |
| `grox_jvm_heap_after_gc_bytes` | Heap que sobrou nas últimas coletas de cada região: subindo sem parar, há vazamento |
| `grox_jvm_nonheap_used_bytes{pool}`, `grox_jvm_nonheap_max_bytes{pool}` | Metaspace e code cache |
| `grox_jvm_gc_collections_total{gc}`, `grox_jvm_gc_seconds_total{gc}` | Coletas e tempo do coletor de lixo |
| `grox_jvm_threads`, `grox_process_cpu_seconds_total`, `grox_process_uptime_seconds` | Threads de plataforma, CPU e tempo no ar |
| `grox_db_connections_active`, `_idle`, `_waiting`, `_max` | Pool de conexões (`waiting`: threads esperando uma conexão) |
| `grox_job_runs_total`, `grox_job_failures_total`, `grox_job_seconds_total` (`{job,trigger}`) | Execuções, falhas e tempo somado de cada job |
| `grox_job_running`, `grox_job_running_seconds` (`{job,trigger}`) | Execuções em andamento e há quanto tempo a mais antiga roda (job preso) |
| `grox_job_last_finished_timestamp_seconds` | Fim da última execução |

Um módulo publica as suas em `GroxModule.metrics(MetricWriter)`.

Alertas que valem a pena:

```promql
grox_jvm_heap_after_gc_bytes / grox_jvm_heap_max_bytes > 0.85                # perto do OutOfMemoryError
grox_job_running_seconds > 1800                                              # job preso há mais de 30 min
increase(grox_job_failures_total[1h]) > 0                                    # job falhando
grox_db_connections_waiting > 0                                              # faltam conexões
```

## Access log

```yaml
grox:
  accessLog:
    enabled: true      # padrão false
    format: text       # ou json
```

Uma linha por requisição no logger `grox.access`:

```
127.0.0.1 admin "GET /usuario/index" 200 12ms usuario.index
```

Com `format: json`, uma linha JSON por requisição. O IP é o do cliente quando a requisição vem de um proxy confiável (`grox.http.trustedProxies`), e o usuário vem de `request.userPrincipal`.

## Logs

O Grox usa SLF4J; a aplicação escolhe a implementação (`slf4j-simple`, Logback...). Loggers úteis:

| Logger | |
|---|---|
| `grox.access` | Access log |
| `org.grox.plugins.console.WebConsole` | Execuções do console |
| `org.grox` em debug | Actions registradas, GSPs compiladas |

`dataSource.logSql: true` (e `formatSql`) mostra o SQL. A subida registra o tempo de cada fase (`Subida por fase`).

## Desligamento gracioso

O `close()` da aplicação, chamado também pelo shutdown hook no `SIGTERM`, faz em ordem:

1. muda o `/health` para `OUT_OF_SERVICE` (o balanceador para de mandar tráfego);
2. para de aceitar conexões;
3. espera as requisições em andamento **terminarem de ser escritas**, até `grox.shutdown.timeout` (padrão 30 s); nesse período as respostas saem com `Connection: close`;
4. encerra jobs, `BootStrap.destroy`, atores, services, sessões e banco.

Em Kubernetes, deixe o `terminationGracePeriodSeconds` maior que `grox.shutdown.timeout`.

## Progresso da subida

Como o módulo `grails-startup-progress` do Grails 8.1, já incluso no Grox. Em development, a porta abre logo no começo da subida, e quem a abre vê como ela vai, em vez de uma conexão recusada:

- **Um navegador** recebe a página de progresso: o estágio (artefatos, módulos, services e beans, web, Hibernate, BootStrap, plugins e jobs), a barra, o que roda agora, as tarefas e as fases mais lentas até ali. Ela recarrega o endereço aberto quando a aplicação fica pronta, **depois do BootStrap**.
- **Os demais clientes** recebem `503` em texto, com `Retry-After: 5` e o cabeçalho `Grails-Startup-Phase`.
- **Se a subida falha**, a página mostra a exceção e o stack trace. Se um navegador acompanhava a página, a subida espera até 5 s ele receber a falha, fecha a porta e termina como antes.

A subida escreve no log o endereço com o token que mostra os detalhes:

```
Progresso da subida: http://localhost:8080/?grailsStartupToken=Xf3...
```

O token tem 256 bits, é sorteado a cada JVM e só vai para o log: ver os detalhes exige o mesmo acesso que ler o log. Abrir o endereço grava um cookie `HttpOnly; SameSite=Strict` e redireciona para o endereço sem o token. Sem ele, a página mostra só a barra (os detalhes nem saem do servidor).

### Relatório

Pronta a aplicação, `/__grails/startup` mostra quanto levou cada fase e cada tarefa: como página ou, com `Accept: application/json` ou `?format=json`, como JSON, para acompanhar o tempo de subida no CI. O log traz o endereço com o token (`Relatório da subida: ...`).

```bash
curl -s 'http://localhost:8080/__grails/startup?format=json'    # sem o cookie: só estágio e tempo total
```

### Tarefas da aplicação

Trabalho longo da subida (carga de tabelas, aquecimento de cache) aparece na página como "n de m, agora em X" com a `StartupTask` do Grails. Sem nada registrando a subida (em produção, por padrão), ela não faz nada:

```groovy
import grails.boot.StartupTask

class BootStrap {
    def grailsApplication

    def init = { servletContext ->
        StartupTask.start(grailsApplication.mainContext, 'Carregando tabelas', tabelas.size()).withCloseable { task ->
            tabelas.each { t -> task.startItem(t.nome); carregar(t) }
        }
    }
}
```

Fora do módulo Grails, a mesma tarefa é `org.grox.management.StartupProgress.task(descricao, total)`. O Grox já reporta a construção do `SessionFactory` do Hibernate, que roda em paralelo.

### Abrir o navegador

`grails.startup.progress.openBrowser: true` abre o navegador na página (já com o token) ao começar a subida. O `run` repassa à aplicação toda propriedade Gradle `grails.startup.progress.*`, então dá para ligar só para você, em todos os projetos, em `~/.gradle/gradle.properties`, ou numa execução:

```bash
./gradlew run -Pgrails.startup.progress.openBrowser
```

As chaves estão em [Configuração](../referencia/configuracao.md#progresso-da-subida-grailsstartupprogress). A página nunca abre com `server.port: 0` (testes).

## Subida rápida

### Desenvolvimento

O `gradle run` usa JIT só C1 (`-XX:TieredStopAtLevel=1`): a subida fica de 25% a 40% mais rápida. `grox { fastDevStartup = false }` no `build.gradle` desliga (por exemplo, para medir desempenho).

O Hibernate e os metadados das domain classes sobem em paralelo com o resto (`grox.startup.parallel`, padrão `true`), e só as entidades alvo de many-to-one ganham proxy (`grox.data.proxies: auto`).

### Produção: AOT cache (JDK 25+)

```bash
./gradlew installDist aotCache
```

O `aotCache` faz uma execução de treino da aplicação instalada: ela sobe numa porta aleatória, encerra ao ficar pronta e deixa o cache em `build/install/<app>/lib/grox.aot`.

- O script `bin/<app>` usa o cache quando o arquivo existe.
- O treino usa a configuração do ambiente, inclusive o banco: rode com as mesmas variáveis de produção.
- Qualquer `installDist` depois disso apaga o cache: rode `aotCache` por último.
- O log de subida diz se ele entrou: `AOT cache: em uso`, `recusado pela JVM` (aviso; a app sobe sem ele, mais devagar) ou `não usado`. Fora do Linux, só diz que está configurado.
- O cache vale para aquele JDK e aquele classpath. Com outro, a JVM avisa e sobe sem ele.
- Só funciona com classpath de JARs, por isso fica na distribuição e não no `run`.

### Proxies do Hibernate no build

*(extensão Grox)* O Hibernate gera a cada subida uma classe de proxy lazy para cada entidade alvo de many-to-one. Com a opção ligada, o build as gera uma vez e as põe no jar:

```groovy
grox { precompileProxies = true }   // padrão: false
```

- **Ganho:** numa app com 22 entidades (14 com proxy) e AOT cache, a subida caiu em média de 7,5 s para 6,3 s (de 0,3 a 1,8 s a menos, conforme a rodada), e a memória, de 421 MB para 393 MB. As requisições usam os mesmos proxies de antes.
- **Custo:** a tarefa `compileProxies` soma alguns segundos ao build. Ela só lê as classes compiladas: não sobe a app nem abre o banco.
- **Se a tarefa falhar:** ela inicializa as domain classes. Um `static` que dependa da app no ar (um bean, a configuração) quebra a geração; mova-o ou desligue a opção.
- **O que faltar** o Hibernate gera na subida, como sem a opção. É o caso das entidades extras de `grox.data.proxies: all`.
- O `run` e os testes não usam os proxies do build.

## Diferenças para o Grails

| Recurso | Grox |
|---|---|
| Actuator | Formato próprio (não Micrometer); health, info, metrics e prometheus |
| Access log | `grox.accessLog` (no Grails, do container) |
| Desligamento | Gracioso por padrão, com `OUT_OF_SERVICE` |
| AOT cache | Tarefa `aotCache` *(extensão Grox)* |
| Proxies do Hibernate no build | `grox { precompileProxies = true }` *(extensão Grox)* |
| Progresso da subida | As chaves e a página do Grails 8.1, sem dependência a acrescentar. Servida pelo próprio Netty (o Grails sobe um servidor do JDK e depois o troca pelo Tomcat). Acompanha só a primeira subida, não as recargas. Mostra fases e módulos, não bean a bean |

## Veja também

- [Implantação em produção](../recomendacoes/implantacao.md)
- [Desempenho](../recomendacoes/desempenho.md)
- [Configuração](../referencia/configuracao.md)
- [Plugins e tarefas Gradle](../referencia/gradle.md)
- [Recarga em desenvolvimento](recarga.md)
