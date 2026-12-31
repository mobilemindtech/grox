# Sessões, transações e eventos

Este capítulo explica quando existe uma sessão do Hibernate, como as transações funcionam (`save`, `withTransaction`, `@Transactional`, `transactionManager`), o que é gravado e o que não é, e como reagir a eventos de persistência (`beforeInsert`, `@Listener`, dirty checking).

## A sessão de dados

| Onde | Sessão |
|---|---|
| Action de controller ou rota do `grox-dsl` | **Uma por invocação**, aberta no primeiro acesso ao banco e mantida até o fim da **renderização da view** (open session in view): associações lazy funcionam na GSP |
| Página de login e views de erro | Também têm sessão (layout ou TagLib que lê coleção lazy funciona) |
| Service-ator chamado pela action | Usa a sessão de quem chamou (quem chama fica bloqueado, então nunca há duas threads na mesma sessão) |
| Tarefa assíncrona (`task { }`) | Sessão própria, aberta sob demanda: entidades carregadas na action chegam desanexadas |
| BootStrap, jobs, testes, threads próprias | Cada chamada do GORM abre e fecha a sua. Para agrupar, use `withTransaction` ou `withNewSession` |

A sessão é **preguiçosa**: uma action que não toca o banco não paga a abertura nem a resolução do tenant.

## `save()` e `delete()`

```groovy
livro.save()                              // valida, grava; null se inválido
livro.save(flush: true)                   // força o flush
livro.save(failOnError: true)             // ValidationException se inválido
livro.delete(flush: true)
```

`save()` aplica os timestamps, chama `beforeInsert`/`beforeUpdate`, valida e faz `persist` (ou `merge`, se a entidade estiver destacada). Tudo dentro de `withTransaction`: participa da transação aberta ou abre uma e faz commit ao final. Uma instância destacada (carregada em outra sessão) recebe de volta a versão gravada, no flush e no commit: dá para salvá-la de novo, na mesma sessão ou em outra. No rollback, ela volta à versão que tinha.

Violações de restrição do banco viram `DataIntegrityViolationException` (o nome do Spring) em todos os pontos onde o SQL sai: no `save` (com id `IDENTITY`, o `INSERT` sai na hora), no `delete`, no `flush`, no `executeUpdate` e no commit (alterações feitas só por dirty checking).

### Alterações sem `save()`

Uma entidade carregada e alterada **só é gravada por `save()`** ou dentro de uma transação que faça commit. No fim da requisição não há flush automático fora de transação, a não ser com `hibernate.flush.mode: AUTO` (como no Grails): aí o que a action mudou é gravado quando ela termina, antes da view, se ela não lançou exceção. Com `hibernate.allow_update_outside_transaction: true`, esse flush sai em autocommit; sem ela, numa transação.

```groovy
def l = Livro.get(1)
l.titulo = 'Novo'            // não é gravado sozinho numa action comum
l.save()                     // agora sim
```

Depois de uma validação que falhou, chame `discard()` antes de seguir, para que outra transação na mesma requisição não grave o estado inválido.

Outros métodos de instância: `refresh()`, `discard()`, `attach()`, `merge()`, `isAttached()`, `ident()`.

## Transações programáticas

```groovy
Livro.withTransaction { status ->
    new Livro(titulo: 'A').save()
    if (algoErrado) status.setRollbackOnly()
}
Livro.withNewTransaction { ... }           // sessão e transação novas
Livro.withSession { session -> session.flush() }
Livro.withNewSession { session -> ... }
```

`withTransaction` participa de uma transação já aberta ou abre uma nova. Como no Spring e no Grails, uma participante que lança exceção (ou chama `status.setRollbackOnly()`) marca a transação **inteira**: mesmo que quem chamou capture a exceção, a externa desfaz tudo no fim e lança `UnexpectedRollbackException`. Só o `setRollbackOnly()` da própria transação externa desfaz sem exceção.

```groovy
Livro.withTransaction {
    new Livro(titulo: 'A').save()
    try {
        pagamentoService.debitar()   // @Transactional: participa; grava e depois lança
    } catch (e) {
        log.warn 'falhou'           // capturar não salva o commit: nada é gravado, e sai UnexpectedRollbackException
    }
}
```

## Services transacionais

```groovy
import grails.gorm.transactions.Transactional
import grails.gorm.transactions.ReadOnly

@Transactional
class PedidoService {
    Pedido fechar(Long id) { ... }

    @ReadOnly
    List<Pedido> abertos() { ... }
}
```

- Na classe ou em métodos. Cada chamada **externa** roda em transação; chamadas internas (`this.x()`) não passam pelo proxy.
- O `@org.springframework.transaction.annotation.Transactional` também vale.
- `propagation = Propagation.REQUIRES_NEW` roda em sessão e transação novas. `SUPPORTS`, `NOT_SUPPORTED` e `NEVER` não abrem transação; `MANDATORY` exige uma em andamento.
- `isolation`, `timeout`, `rollbackFor` e `noRollbackFor` são aceitos, mas ainda sem efeito. `@ReadOnly` e `readOnly = true` abrem a transação com a sessão em `FlushMode.MANUAL` e as entidades carregadas como somente leitura: alterações feitas nelas não vão ao banco. Participando de uma transação de escrita já aberta, vale o modo dela, como no Spring. `static transactional` não é suportado.
- `TransactionAspectSupport.currentTransactionStatus()` devolve o status corrente (`NoTransactionException` sem transação).
- Métodos sem anotação num service que tem outros transacionais só delegam ao objeto real, com as dependências injetadas.

Detalhes do proxy em [Services e injeção de dependências](services.md).

## `transactionManager`

Para código que usa a API do Spring:

```groovy
def transactionManager

def status = transactionManager.getTransaction(new DefaultTransactionDefinition())
try {
    ...
    transactionManager.commit(status)
} catch (e) {
    transactionManager.rollback(status)
    throw e
}
```

Opera sobre a sessão corrente. No uso programático, só `REQUIRED`, `SUPPORTS` e `MANDATORY`. O bean `sessionFactory` também existe: `sessionFactory.currentSession` é a sessão corrente.

`withTransaction` também aceita as propriedades da transação do GORM, com as mesmas regras do `@Transactional`:

```groovy
Livro.withTransaction(propagationBehavior: TransactionDefinition.PROPAGATION_REQUIRES_NEW) { ... }
Livro.withTransaction(readOnly: true) { ... }
```

## SQL direto na transação

O bean `dataSource` participa da transação corrente, como no Grails: dentro dela, `new Sql(dataSource)` usa a mesma conexão da sessão. O SQL direto vê o que a transação já gravou (depois do flush), não espera os bloqueios dela e é desfeito no rollback.

```groovy
Conta.withTransaction {
    conta.save(flush: true)
    new Sql(dataSource).executeUpdate('update conta set saldo = saldo + ? where id = ?', [10, conta.id])
}
```

`close()` não fecha essa conexão. `commit()` e `rollback()` chamados nela agem sobre a transação inteira. Sem transação em andamento, cada `getConnection()` devolve uma conexão do pool.

## Depois do commit: `TransactionSynchronizationManager`

Para rodar algo só depois que a transação corrente fizer commit, como no Spring:

```groovy
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager

if (TransactionSynchronizationManager.isSynchronizationActive()) {
    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
        @Override
        void afterCommit() {
            Livro.withTransaction(propagationBehavior: TransactionDefinition.PROPAGATION_REQUIRES_NEW) {
                Tenants.withId(tenantId) { Livro.get(id)?.delete(flush: true) }
            }
        }
    })
}
```

- Os callbacks são `beforeCommit`, `beforeCompletion`, `afterCommit` e `afterCompletion(status)`, com `STATUS_COMMITTED` ou `STATUS_ROLLED_BACK`. No rollback, só o `afterCompletion` é chamado.
- No `afterCommit` a transação original já terminou: para gravar, abra uma nova.
- Sem transação em andamento, `registerSynchronization` lança `IllegalStateException`, como no Spring; confira antes com `isSynchronizationActive()`.
- Um uso comum: excluir outra entidade a partir de um evento `beforeDelete`/`afterDelete`. Dentro do evento, o `delete()` entraria na fila de exclusões que o flush está percorrendo.

## Eventos da domain class

```groovy
class Usuario {
    String senha
    def beforeInsert() { senha = Passwords.encode(senha) }
    def beforeUpdate() { if (isDirty('senha')) senha = Passwords.encode(senha) }
    def beforeDelete() { ... }
    def beforeValidate() { ... }               // ou beforeValidate(List propriedades)
    def afterInsert() { ... }                  // também afterUpdate, afterDelete e afterLoad
}
```

- `beforeInsert`/`beforeUpdate` rodam no `save()` (antes da validação) e também no flush de uma entidade alterada **sem** `save()` (dirty checking) ou salva por cascata, como no GORM. Nesse caso, o `lastUpdated` é atualizado, e o que o evento muda na entidade vai para o SQL. Uma entidade que passou pelo `save()` não dispara de novo no flush.
- `beforeDelete` roda no `delete()`.
- `beforeValidate` roda no início do `validate()` (e do `save()`), também em command objects.
- `afterInsert`, `afterUpdate`, `afterDelete` e `afterLoad` rodam depois do SQL (ou da carga).
- Dentro dos eventos `after*` (e dos `before*` disparados pelo flush), a sessão fica em `FlushMode.MANUAL`, como no GORM: dá para consultar o banco, mas a consulta não grava antes as alterações pendentes da sessão. Elas vão no próximo flush ou no commit.

## Listeners

Para lógica fora da entidade, como o `UserPasswordEncoderListener` gerado pelo spring-security:

```groovy
import grails.events.annotation.gorm.Listener
import org.grails.datastore.mapping.engine.event.PreUpdateEvent

class UserPasswordEncoderListener {
    SpringSecurityService springSecurityService

    @Listener(User)
    void onPreUpdateEvent(PreUpdateEvent event) {
        User u = event.entityObject as User
        if (u.isDirty('password')) event.entityAccess.setProperty('password', springSecurityService.encodePassword(u.password))
    }
}
// resources.groovy: userPasswordEncoderListener(UserPasswordEncoderListener)
```

- O bean é registrado no `resources.groovy`, ou o método `@Listener` fica num service.
- Eventos (pacote `org.grails.datastore.mapping.engine.event`): `PreInsertEvent`, `PreUpdateEvent`, `PreDeleteEvent` e os `PostInsertEvent`, `PostUpdateEvent`, `PostDeleteEvent`.
- `event.cancel()` num `Pre*` cancela a gravação.
- Também funcionam listeners no estilo do GORM, que estendem `AbstractPersistenceEventListener` (`onPersistenceEvent`, `supportsEventType`), registrados no `resources.groovy` com `ref('hibernateDatastore')` no construtor ou como services:

```groovy
class AuditoriaListener extends AbstractPersistenceEventListener {
    AuditoriaListener(Datastore ds) { super(ds) }
    protected void onPersistenceEvent(AbstractPersistenceEvent e) { ... }
    boolean supportsEventType(Class<? extends ApplicationEvent> t) { t in [PreInsertEvent, PreUpdateEvent] }
}
// resources.groovy: auditoriaListener(AuditoriaListener, ref('hibernateDatastore'))
```

`PreInsert`/`PreUpdate` disparam no `save()` e também no flush de uma alteração feita sem `save()`; `PreDelete`, no `delete()`.

## Dirty checking

```groovy
u.isDirty()                   // alguma propriedade mudou
u.isDirty('email')
u.getPersistentValue('email') // valor carregado do banco
u.dirtyPropertyNames          // ['email', ...]
```

A comparação é com o estado carregado do banco. Uma instância nova ou destacada conta como alterada.

## Diferenças para o Grails

| Recurso | Grox |
|---|---|
| Flush no fim da requisição de entidades alteradas sem `save()` | Não acontece fora de transação |
| `static transactional` | ❌ |
| `isolation`/`timeout`/`rollbackFor` | Aceitos, sem efeito |
| Sessão em tarefas assíncronas | Própria da tarefa (a Session do Hibernate não é thread-safe) |

## Veja também

- [Domain classes](domain.md)
- [Services e injeção de dependências](services.md)
- [Actions assíncronas](async.md)
- [Concorrência: atores e virtual threads](concorrencia.md)
- [Plugins reimplementados](plugins.md) (auditoria)
