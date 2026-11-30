# Auditoria Técnica de Java, Spring Boot e JPA/Hibernate — SIGA-UBS

**Data da revisão:** 29 de novembro de 2026<br>
**Escopo:** boas práticas de Java, Spring Boot, desempenho, JPA/Hibernate e testes no código em `src/main/java` e nas configurações `application*.properties`/Dockerfiles<br>
**Referencial:** skill `modern-java` (práticas gerais, por versão do Java e enterprise/Spring/JPA)<br>
**Classificação:** revisão estática de código e configuração; nenhuma medição de carga ou profiling (JFR) foi executada

## 1. Base técnica detectada

| Item | Versão | Origem |
|---|---|---|
| Alvo de compilação | **Java 21** | `<java.version>21</java.version>` no `pom.xml` |
| Runtime de produção | Temurin 21 JRE (Alpine) | `Dockerfile.prd:20` |
| Spring Boot / Spring Framework | 4.0.3 / 7.0.5 | `pom.xml` (parent) e árvore de dependências |
| Hibernate ORM | 7.2.4.Final | árvore de dependências |
| HikariCP / MySQL Connector/J | 7.0.2 / 9.6.0 | árvore de dependências |
| Preview do Java | desabilitado | nenhum `--enable-preview` no build |

> **Atualização (29/11/2026):** alvo de compilação e runtime migrados para **Java 25** (`<java.version>25</java.version>`; imagens `eclipse-temurin:25.0.5.1_2`, JDK jammy no build e JRE Alpine no runtime). Também o JaCoCo passou para 0.8.14, com suporte oficial ao bytecode do Java 25. Verificações feitas: `clean verify` com `release 25` (232 testes e regras de cobertura), `MySqlSecurityIT` contra MySQL 8.0.43 via Testcontainers, nenhum aviso de leitura de bytecode do JaCoCo ou do ArchUnit, e build das três imagens Docker (55 templates JTE pré-compilados no `Dockerfile.prd`). O restante desta seção descreve a base no momento da revisão.

As recomendações usam apenas recursos **finais do Java 21** e APIs disponíveis no Spring Framework 7.0.5. O JDK 25 instalado localmente não foi considerado alvo.

## 2. Resultado executivo

A base está em bom estado nos pontos que mais costumam causar problema em aplicações Spring/JPA: `open-in-view=false`, `ddl-auto=validate`, paginação em duas etapas (ids → fetch), `@Version` com `UPDATE` atômico condicional nas vagas, `equals/hashCode` adequados para entidades, isolamento multi-tenant com `@TenantId` e `tenant_id` explícito em todas as queries nativas.

Os achados de maior impacto são:

1. **O cache do modo manutenção não funciona.** É uma auto-invocação, então toda requisição de tenant faz um `SELECT`, inclusive as de CSS/JS (S1).
2. **O fuso horário é inconsistente em produção Docker.** A JVM roda em UTC enquanto a rotina usa America/Sao_Paulo (S2).
3. **Há associações to-one `EAGER` por padrão** em seis relacionamentos, além de um `@OneToOne` inverso que nunca é lazy (J1).

| ID | Área | Achado | Prioridade | Esforço |
|---|---|---|---|---|
| S1 | Spring | Cache de manutenção ignorado por auto-invocação | **Alta** — ✅ corrigido | Baixo |
| S2 | Spring/Java | JVM em UTC no Docker de produção | **Alta** — ✅ corrigido | Baixo |
| S3 | Spring | Entidades JPA mutáveis guardadas em cache | Baixa — reavaliado, não aplicado | Médio |
| S4 | Spring/JPA | Leituras sem `@Transactional(readOnly = true)` (dashboard: ~10 transações por tela) | Média — ✅ corrigido | Baixo |
| J1 | JPA | To-one `EAGER` por padrão e `@OneToOne` inverso | Média — ✅ corrigido (exceto inverso) | Médio |
| V1 | Concorrência | Virtual threads em runtime Java 21: verificar pinning | Média — ✅ resolvido com Java 25 | Baixo |
| J2 | Hibernate | `IDENTITY` desativa batch de INSERT | Baixa | — |
| S5 | Spring | Spring Retry externo → resiliência nativa do Spring 7 | Baixa — ✅ corrigido | Baixo |
| S6 | Spring | Injeção por setter remanescente | Baixa — ✅ corrigido | Baixo |
| S7 | Spring | Cache sem TTL | Baixa — ✅ corrigido | Baixo |
| V2 | JPA | Transação longa e `clearAutomatically` na rotina | Baixa | Médio |
| J3 | Hibernate | `@DynamicUpdate` sem justificativa medida | Baixa — ✅ medido, mantido | Baixo |
| J4 | JPA | Padrão `(:p IS NULL OR …)` depende de `useServerPrepStmts=false` | Informativo | — |
| L1–L3 | Java 21 | Pequenas modernizações de linguagem | Baixa — ✅ corrigido | Baixo |

## 3. Spring Boot / Spring Framework

### S1 — Cache do modo manutenção nunca é usado (Alta)

`SystemMaintenanceService.getCurrent()` tem `@Cacheable`, mas `isEnabled()` (`SystemMaintenanceService.java:30`) o chama via `this`. Auto-invocação não passa pelo proxy do Spring, então nem o cache nem o `@Transactional` são aplicados.

O `TenantResolutionFilter` chama `systemMaintenanceService.isEnabled()` (`TenantResolutionFilter.java:109`) em **toda requisição de tenant**, inclusive `/css/**` e `/js/**`. O filtro não tem `shouldNotFilter`. O resultado é um `SELECT` em `system_maintenance` por requisição.

**Correção:** no filtro, usar `systemMaintenanceService.getCurrent().isEnabled()` (chamada externa, passa pelo proxy) e remover `isEnabled()` do serviço. Se o `isEnabled()` precisar ficar, adicionar um teste com `@SpringBootTest` que verifique uma única consulta ao repositório em duas chamadas.

> **Status (29/11/2026): corrigido.** `SystemMaintenanceService.isEnabled()` foi removido. O `TenantResolutionFilter` e o `TenantManagementController` passaram a chamar `getCurrent().isEnabled()`, que passa pelo proxy. O `TenantInfrastructureTest` ganhou um caso para o encaminhamento à manutenção global (503 + `/maintenance`), que não tinha cobertura.

### S2 — Fuso horário inconsistente em produção (Alta)

- `Dockerfile.railway:26` define `-Duser.timezone=America/Sao_Paulo`, mas `Dockerfile.prd:25` e `docker-compose-prd.yml` não. A imagem Temurin roda em **UTC**.
- O cron (`schedule.cron.contemplation.zone`), o Jackson e o `ContemplationJobExecutionService` usam America/Sao_Paulo.
- Existem **44 chamadas** a `LocalDateTime.now()`/`LocalDate.now()`/`YearMonth.now()` sem zona nem `Clock`. Exemplos: datas de auditoria, `requestDate` da marcação, regra dos 4 meses em `ContemplationScheduleService.contemplatedBy`, mês de referência das vagas e dashboard.

Consequências em produção Docker:
- os horários de criação e atualização são gravados em UTC e exibidos sem conversão, 3 horas adiantados;
- os limites de dia e de mês do dashboard ficam deslocados entre 21h e 0h.

**Correção imediata:** adicionar `-Duser.timezone=America/Sao_Paulo` ao `JAVA_OPTS` do `Dockerfile.prd`, ou `TZ=America/Sao_Paulo` no compose, igual ao Railway.

**Correção estrutural:** o bean `Clock` (America/Sao_Paulo) já existe em `SigaubsApplication`. Injetá-lo nos serviços que decidem regras com base em data, começando por `ContemplationScheduleService`/`QueuePriorityPolicy`, `MedicalSlotService.findAvailableSlotsByReferenceMonth` e `DashboardService`. Isso também torna os testes determinísticos.

> **Status (29/11/2026): corrigido.**
> - `-Duser.timezone=America/Sao_Paulo` foi adicionado ao `JAVA_OPTS` do `Dockerfile` e do `Dockerfile.prd`.
> - O `Clock` passou a ser injetado em `ContemplationScheduleService` (data da execução, regra dos 4 meses e mês de referência), `MedicalSlotService` (mês de referência das vagas e data de criação) e `DashboardService` (meses, "hoje" e lease expirada).
> - `DashboardRepository.countTodayContemplations` deixou de usar `CURDATE()`, que segue o fuso do servidor MySQL, e recebe o dia calculado pelo `Clock`.
> - `DashboardServiceTest` e `MedicalSlotServiceTest` usam um `Clock.fixed` em 31/07 22:30 de São Paulo (01/08 em UTC); se o fuso voltar a divergir, os testes falham.
>
> As demais chamadas `now()` (datas de auditoria em outros serviços e o corte dos 4 meses em `AppointmentRepositoryCustomImpl`) ficam corretas pelo fuso da JVM e podem migrar para o `Clock` aos poucos.

### S3 — Entidades JPA mutáveis em cache (Média)

`BasicHealthUnitService.findAllUBS()` e `SpecialtyService.findSpecialties()` guardam `List<BasicHealthUnit>`/`List<Specialty>` no Caffeine. São entidades desanexadas, mutáveis e **compartilhadas entre requisições e threads**, e têm coleções `@OneToMany` lazy que lançam `LazyInitializationException` fora da transação. Se alguma instância do cache for alterada ou passada para `save()`, dados antigos vazam ou são gravados.

`TenantResolverService` já faz o certo: guarda o record imutável `TenantContext`.

**Correção:** guardar records de projeção (`record UbsOption(Long id, String name)`, `record SpecialtyOption(Long id, String title)`) e ajustar os templates. Como alternativa, cachear só os ids e nomes.

> **Reavaliação (29/11/2026): não aplicado.** As listas em cache só alimentam `selects` nos templates, que leem `getId()`, `getName()`, `getTitle()`, `getDescription()` e `getActive()`. Nenhum código altera essas instâncias nem as passa para `save()`, e o acesso a coleções lazy está coberto pelo `ScreenRenderingSmokeTest`. A troca por records mudaria 13 templates (parâmetros JTE tipados) sem corrigir um problema real. Revisitar se alguma lista em cache passar a ser usada fora da renderização.

### S4 — Leituras sem transação somente-leitura (Média)

Métodos de leitura sem `@Transactional(readOnly = true)` (nem na classe):

- `DashboardService.loadDashboardData`: ~10 chamadas ao `DashboardRepository` (anotado na classe), ou seja **~10 transações e 10 checkouts de conexão por carregamento da home**, sem um snapshot consistente entre os números.
- `AppointmentService`: `findBySpecialtyIdAndProcedureType`, `findPatientOpenAppointments`, `findProcedureTypeTotal`, `findMedicalProceduresTotal`.
- `MedicalSlotService`: `findMedicalSlotsPaginated`, `findAvailableSlots*`.
- `SystemUserService`: `findSystemUsersPaginated`, `findSystemUserByNameContaining`, `getRolesNotAdminAndNotManagement`.
- `ContemplationService.findContemplationsByUBSAndSpecialty`, `SpecialtyService.findFetchedSpecialty`, `PatientService.searchNativePatients`, `TenantSessionService.list*`, `AdminSmsUserService.find*`.

Os métodos de repositório customizados (`*RepositoryCustomImpl`) que fazem 2–3 queries (ids, count, fetch) sem transação externa podem usar uma sessão por query. Com `readOnly = true`, o Spring marca a conexão como somente-leitura e o Hibernate usa `FlushMode.MANUAL`, sem *dirty checking* nem snapshot das entidades carregadas.

**Correção:** `@Transactional(readOnly = true)` nesses métodos, ou na classe com `@Transactional` explícito nas escritas. Prioridade: `loadDashboardData`.

> **Status (29/11/2026): corrigido**, com duas ressalvas:
> - Métodos de serviço que fazem uma única chamada a um repositório Spring Data já rodavam em transação somente-leitura (herdada do `SimpleJpaRepository`). Neles a anotação só move a fronteira para o serviço; o ganho real fica nos métodos com várias consultas, sobretudo `loadDashboardData`.
> - `AdminSmsUserService.find*` **não** foi anotado: ele troca o `TenantContextHolder` antes de abrir a transação via `TransactionTemplate`. Um `@Transactional` no método abriria a sessão antes da troca, com o tenant errado. `TenantSessionService.list*` (só JDBC e Spring Session) e `TenantManagementService.getStatuses` (sem acesso a banco) também ficaram de fora.

### S5 — Spring Retry → resiliência nativa do Spring Framework 7 (Baixa, usável agora)

O `spring-retry` 2.0.12 está fixado manualmente (`pom.xml:101`), junto com `spring-aspects` (`pom.xml:106`), que hoje só serve ao retry: não há nenhum `@Aspect` no projeto. O Spring Framework 7.0.5, já presente, oferece `org.springframework.resilience.annotation.@Retryable`, `@EnableResilientMethods` e `org.springframework.core.retry.RetryTemplate`.

**Migração de `ContemplationScheduleV2`:** trocar `@EnableRetry` por `@EnableResilientMethods` e mover o conteúdo do `@Recover` para um `try/catch` no método agendado, porque não existe `@Recover` nativo. Depois, remover as duas dependências. Preservar a semântica atual: 4 tentativas no total (= 3 *retries*), 5 s de intervalo, só `RuntimeException`.

> **Status (29/11/2026): corrigido, com `RetryTemplate` em vez da anotação.** O job usava o `RetrySynchronizationManager` para registrar "Tentativa X de Y" e a mensagem do erro anterior, e o `@Retryable` nativo não oferece equivalente. Por isso a escolha foi o `RetryTemplate` com `RetryListener` (`org.springframework.core.retry`):
> - saem `@Retryable`, `@Recover`, `@Backoff`, `@EnableRetry` e as dependências `spring-retry` e `spring-aspects`;
> - o retry deixa de depender de proxy;
> - o `try/catch` de `RetryException` substitui o `@Recover`;
> - o intervalo virou a propriedade `schedule.contemplation.retry-delay` (padrão `5s`).
>
> O `ContemplationScheduleV2Test` cobre as 4 tentativas, a parada após um sucesso e a numeração dos logs.

### S6 — Injeção por setter remanescente (Baixa)

Os três `@Autowired` que sobraram ficam em setters:

- `BasicHealthUnitService.setSystemUserService` (`:42`) parecia esconder um ciclo `BasicHealthUnitService ↔ SystemUserService`. Na verificação, o ciclo não existe: o `SystemUserService` não depende do `BasicHealthUnitService` (nem no código original).
- `PatientRepositoryCustomImpl.setValidationUtils` (`:30`) e `SystemUserRepositoryImpl.setValidationUtils` (`:32`) injetam um bean sem estado cuja única função é verificar se um valor está vazio. Tornar `ValidationUtils.attrIsNotNull` estático (ver L1), ou usar `org.springframework.util.ObjectUtils.isEmpty`, elimina os dois setters.

> **Status (29/11/2026): corrigido.** `ValidationUtils` virou utilitário estático e os dois setters dos repositórios foram removidos. O `SystemUserService` passou para o construtor do `BasicHealthUnitService`, e o contexto sobe sem referência circular. Não resta nenhum `@Autowired` no código de produção.

### S7 — Cache sem TTL (Baixa)

O `spring.cache.caffeine.spec` tinha só `maximumSize=500`, sem expiração. Alterações feitas direto no banco só apareciam depois de reiniciar a aplicação.

> **Correção da revisão:** a versão anterior deste item dizia que `unless = "#result == null"` deixava slugs inexistentes no cache, porque `Optional.empty()` não é `null`. **Isso estava errado:** o Spring Cache desembrulha `Optional` antes de avaliar `unless`, então `#result` já é o `TenantContext` ou `null`, e resultados vazios nunca foram cacheados. O teste `TenantResolverCacheTest.naoDeveCachearSlugInexistente` documenta esse comportamento.

> **Status (29/11/2026): corrigido.** Adicionado `expireAfterWrite=10m` ao `spring.cache.caffeine.spec`, que vale para todos os caches (`tenants`, `especialidades`, `ubs`, `systemMaintenance`).

## 4. Concorrência e virtual threads (Java 21)

### V1 — Pinning de virtual threads (Média, verificar)

`spring.threads.virtual.enabled=true` em runtime **Java 21**. Até o JDK 23, uma virtual thread bloqueada dentro de `synchronized` prende a *carrier thread*. Isso foi resolvido no JDK 24 (JEP 491), mas o alvo e a imagem continuam no 21.

O pool Hikari de 40 conexões limita o recurso escasso, o banco, e não as threads, o que está correto. O `TenantContextHolder` (ThreadLocal) é limpo no `finally` do filtro, o que é adequado com virtual threads.

**Ação:** rodar um teste de carga com JFR e o evento `jdk.VirtualThreadPinned` (limite padrão de 20 ms) cobrindo login, fila e dashboard, para confirmar que Connector/J 9.6, Hibernate e Spring Session JDBC não causam pinning relevante. Não colocar virtual threads em pool.

> **Status (29/11/2026): resolvido pela migração para Java 25.** O JEP 491 (JDK 24, incluído no Java 25 LTS) eliminou o pinning em `synchronized`; ele só persiste em chamadas nativas (JNI/FFM), que esta aplicação não faz em caminhos relevantes (Connector/J é Java puro). A medição com JFR deixou de ser necessária.

### V2 — Rotina de contemplação em uma transação longa por tenant (Baixa)

`ContemplationScheduleService` processa todas as vagas de um tenant dentro de um único `TransactionTemplate`. Cada contemplação faz `SELECT … FOR UPDATE` na marcação (`AppointmentRepository:30`), e os locks se acumulam até o *commit* do tenant.

Além disso, `decrementIfAvailable`/`incrementIfBelowTotal` usam `@Modifying(clearAutomatically = true)` (`MedicalSlotRepository:32,42`), que limpa o contexto de persistência a cada vaga consumida e força recarregamentos.

À meia-noite e no volume atual, isso é aceitável. Se a fila crescer ou a rotina passar a rodar em horário comercial, usar uma transação por procedimento/vaga (a lease por tenant já garante exclusividade da execução).

## 5. JPA / Hibernate

### J1 — Associações to-one `EAGER` por padrão (Média)

Em JPA, `@ManyToOne` e `@OneToOne` são `EAGER` por padrão. Em consultas JPQL que não usam `JOIN FETCH`, cada associação `EAGER` gera um `SELECT` secundário por linha (N+1), e isso não pode ser desligado por consulta.

| Entidade:linha | Associação |
|---|---|
| `Appointment:58` | `@OneToOne contemplation` |
| `Contemplation:39` | `@ManyToOne medicalSlot` |
| `Contemplation:36` | `@OneToOne(mappedBy) appointment`: lado inverso, **nunca é lazy** sem *bytecode enhancement* |
| `AppointmentStatusHistory:21` | `@ManyToOne appointment` |
| `MedicalProcedure:31` | `@ManyToOne specialty` |
| `Patient:71` | `@ManyToOne basicHealthUnit` |
| `SystemUser:53` | `@ManyToOne basicHealthUnit` |

`Appointment.medicalProcedure/patient` e `MedicalSlot.*` já foram corrigidos para `LAZY`.

**Correção incremental:**
1. `fetch = FetchType.LAZY` em todos os to-one do lado dono.
2. Garantir o carregamento explícito (`JOIN FETCH` ou `@EntityGraph`) nas consultas que alimentam os templates. O padrão já existe em `findByIdWithQueueDetails` e `findFetchedForUpdateById`.
3. Estender o `RepositoryPerformanceContractTest`, que conta *prepared statements*, para cada tela afetada antes de trocar o fetch. Com `open-in-view=false`, qualquer acesso esquecido aparece como `LazyInitializationException`.
4. Para `Contemplation.appointment` (inverso): avaliar remover o mapeamento inverso e buscar a marcação por query, ou mover a FK para que `Contemplation` seja o lado dono.

> **Status (29/11/2026): corrigido para os 6 relacionamentos do lado dono**, que agora são `LAZY`. `Contemplation.appointment` continua `EAGER`, porque o Hibernate não consegue tornar lazy o lado inverso de um `@OneToOne` sem *bytecode enhancement*; todas as consultas de contemplação das telas já fazem `JOIN FETCH` dele.
>
> Como rede de segurança, foi criado o `ScreenRenderingSmokeTest`. Ele faz login real e renderiza, sem transação aberta, as telas que navegam por essas associações: contemplações (três tabelas e detalhe), fila v2 e modal, vagas, pacientes, usuários, UBS e especialidades. Uma verificação de mutação confirmou que ele detecta um `JOIN FETCH` faltando.
>
> O teste encontrou um caso real: no formulário de edição, quem não é ADMIN/SMS vê o nome da UBS do paciente, e a busca usada não carregava a UBS. Corrigido com `@EntityGraph` em `PatientRepository.findById` e `findByIdAndBasicHealthUnit`. A consulta de vagas da rotina passou também a carregar a especialidade.

### J2 — `IDENTITY` desativa batch de INSERT (Baixa, informativo)

Todas as entidades usam `GenerationType.IDENTITY`. Com IDENTITY, o Hibernate precisa do id logo após cada `INSERT` e **não agrupa inserts em batch**. Por isso `hibernate.jdbc.batch_size=50` e `order_inserts=true` só valem para `UPDATE`/`DELETE`; o `saveAll` do lote de vagas executa um `INSERT` por linha.

No MySQL, IDENTITY continua sendo a escolha certa: não há sequences, e o gerador `TABLE` é pior. Se surgir carga de inserção em massa (importação, seed), usar `JdbcTemplate.batchUpdate` com `rewriteBatchedStatements=true` na URL JDBC.

### J3 — `@DynamicUpdate` em quatro entidades (Baixa)

`Appointment`, `Contemplation`, `MedicalSlot` e `Patient` geram `UPDATE`s com conjuntos de colunas variáveis. Isso reduz o reaproveitamento do cache de statements (`cachePrepStmts`) e impede que updates com colunas diferentes entrem no mesmo batch.

O ganho só aparece em tabelas largas com escrita concorrente em colunas disjuntas. Manter onde houver medição que justifique (provavelmente `Patient`) e remover nas demais.

> **Medição (29/11/2026, MySQL 8.0.43 via Testcontainers, Java 25, propriedades de escrita do perfil prd; mediana de 3 rodadas; benchmark pontual, não versionado):**
>
> | Cenário | Com `@DynamicUpdate` | Sem | Statements Hibernate (com / sem) | Comandos no MySQL (com / sem) |
> |---|---|---|---|---|
> | Rotina, 500 contemplações | 1.525 ms | 1.563 ms | 3.508 / 3.508 | 3.515 / 4.015 |
> | 2.000 updates na mesma coluna | 377 ms | 387 ms | 2.001 / 2 | 2.003 / 2.043 |
> | 2.000 updates em colunas alternadas | 374 ms | 391 ms | 2.001 / 2 | 2.003 / 2.043 |
>
> As diferenças de tempo ficam dentro do ruído. Sem a anotação, o Hibernate agrupa os `UPDATE`s em batch, mas o MySQL recebe o mesmo número de comandos, porque a URL JDBC não usa `rewriteBatchedStatements=true` e o Connector/J envia cada statement do batch separadamente. A perda de batch não tem custo nesta configuração, e a aplicação não faz escritas em massa (updates de uma linha por requisição; na rotina, intercalados com outras operações).
>
> **Decisão: manter o `@DynamicUpdate`.** No `Patient`, que não tem `@Version`, ele ainda evita que edições simultâneas de campos diferentes sobrescrevam uma à outra. Só vale revisitar se surgir escrita em massa; nesse caso, medir antes com `rewriteBatchedStatements=true`.

### J4 — Filtros `(:p IS NULL OR col = :p)` (Informativo)

`PatientRepositoryCustomImpl.findPatientsPaginated` usa JPQL fixo com esse padrão. Hoje o MySQL usa índices porque `useServerPrepStmts=false` (`application.properties:65`): o driver envia literais e o otimizador elimina os ramos constantes. Se *server-side prepared statements* forem habilitados, o plano passa a ser genérico e tende a *full scan*. Essa dependência deve ficar documentada junto da propriedade.

`LIKE '%termo%'` em nome e endereço não usa índice. Isso é aceitável no volume de uma UBS, e o autocomplete já usa `FULLTEXT`.

### Pontos positivos já presentes

- `spring.jpa.open-in-view=false` e `ddl-auto=validate`.
- Paginação em duas etapas com `hibernate.query.fail_on_pagination_over_collection_fetch=true`.
- `in_clause_parameter_padding` e `plan_cache_max_size` configurados.
- `equals` por id com `hashCode` constante, robusto para entidades transitórias.
- `@Version` em `Appointment`, `MedicalSlot`, `SystemUser` e `SystemAdmin`; incremento/decremento de vagas por `UPDATE` condicional que também incrementa `version`.
- `@Lock(PESSIMISTIC_WRITE)` nos fluxos de contemplação e administração.
- Consultas por intervalo de datas (`>= :inicio AND < :fim`) em vez de `MONTH()/YEAR()`.
- Multi-tenancy por discriminador (`@TenantId`) e `tenant_id` explícito nas 11 queries nativas do `DashboardRepository` e na busca `FULLTEXT` de pacientes.
- O `COUNT` só roda quando a página vem cheia, coberto por teste no `RepositoryPerformanceContractTest`.

## 6. Linguagem Java 21 (usável agora)

### L1 — `ValidationUtils.attrIsNotNull`

Retorna `Boolean` (boxed) e faz cast manual depois do `instanceof`. Com *pattern matching* (Java 16):

```java
public static boolean attrIsNotNull(Object attr) {
    return attr instanceof String s ? !s.isEmpty() : attr != null;
}
```

Tornar o método estático também resolve dois itens de S6.

> **Status (29/11/2026): corrigido.**

### L2 — `QueueController.loadProcedures` (`:452`)

O `if/else` sobre `String` cai em `CIRURGIA` para **qualquer valor desconhecido**, e uma entrada inválida vira cirurgia sem erro. Converter com `ProcedureType.valueOf(procedureType)`, rejeitando o valor inválido com 400, e passar o enum direto para `findBySpecialtyIdAndProcedureType`. O `if/else` some.

> **Status (29/11/2026): corrigido.** O mesmo padrão existia em `MedicalSlotController.loadProcedure` e `AppointmentController.loadPrioritiesByProcedure`. Nos três, o `@RequestParam` passou a ser `ProcedureType`: o Spring converte o valor e responde 400 quando ele é inválido.

### L3 — Miudezas

- `DashboardRepository:357`: `results.get(0)` → `results.getFirst()` (*sequenced collections*, Java 21).
- Nomes totalmente qualificados no meio do código: `MedicalSlotService:72` (`new java.util.ArrayList<>()`) e `ContemplationService:215,218` (`java.util.Objects.equals`). Trocar por imports.
- Os DTOs de projeção já são records; os DTOs de formulário continuam como classes mutáveis por exigência do *data binding*, o que está correto.

> **Status (29/11/2026): corrigido.** `getFirst()` no `DashboardRepository` e imports no lugar dos nomes qualificados em `MedicalSlotService`, `ContemplationService`, `AppointmentController` e `MedicalSlotController`. As referências qualificadas dentro de strings JPQL ficam, porque a sintaxe as exige.

## 7. Testes

- O bean `Clock` já existe; com S2, os testes de regras temporais (4 meses, mês de referência, lease) passam a usar `Clock.fixed`, como `ContemplationJobExecutionServiceTest` já faz.
- O `RepositoryPerformanceContractTest` é a rede de segurança certa para J1 e S4. Toda tela que mudar de estratégia de fetch deve ganhar um caso de contagem de statements.

## 8. Plano sugerido

1. ~~**S1 e S2**~~: corrigidos em 29/11/2026.
2. ~~**S4**~~ e ~~**S7, L1/S6, L2**~~: corrigidos em 29/11/2026, junto com o guard da fila v2 para usuário sem UBS (`QueueController.findQueueV2`).
4. **J1**: incremental, uma entidade por vez, guiada pelo `RepositoryPerformanceContractTest`.
5. ~~**S5**~~, ~~**S6**~~, ~~**L3**~~ e ~~**J1**~~: corrigidos em 29/11/2026; **S3** reavaliado e não aplicado.
6. ~~**V1**~~ resolvido pela migração para Java 25; ~~**J3**~~ medido e mantido. Resta **V2** (transação da rotina), só se a fila ou o horário de execução mudarem.

## 9. Achados posteriores (29/11/2026)

### P1 — Consulta de vagas da rotina noturna falhava no Hibernate 7 (Crítica) — ✅ corrigido

`MedicalSlotRepository.findAllAvailableSlotsByReferenceMonth`, que carrega as vagas da contemplação automática, comparava `ms.referenceMonth` (um `YearMonth` com `AttributeConverter`) com parâmetros `LocalDate`. O Hibernate 7 recusa o bind (`LocalDate is not assignable to java.time.YearMonth`). A mudança veio em `9057b39` (14/03/2026), no mesmo dia da migração para Spring Boot 4, e passou despercebida porque os testes da rotina mockam o repositório. **Desde então, em qualquer ambiente com esse código, a rotina provavelmente falha ao carregar as vagas e esgota as 4 tentativas.** Vale conferir nos logs de produção a mensagem `[retry] Todas as tentativas da rotina de contemplação falharam`.

**Correção:** as consultas passam parâmetros `YearMonth`, como `ContemplationRepositoryCustomImpl` já fazia. O `RepositoryPerformanceContractTest` passou a executar as duas consultas contra o H2.

### P2 — Contemplação restrita ao mês corrente — ✅ corrigido

Regra confirmada pelo responsável: a contemplação só pode usar vagas do mês corrente, e o administrador pode contemplar manualmente antes da rotina. A consulta do modal filtra pelo mês, e `ContemplationService` recusa vaga de outro mês mesmo em requisição montada à mão (`MedicalSlotService.findCurrentMonthSlot`). Como cada cadastro de lote cria uma linha nova, a consulta devolve todas as vagas do mês: o modal soma o saldo e a contemplação usa a vaga com maior saldo. Antes, duas vagas do mesmo procedimento no mês quebravam o modal com resultado não único.

### P3 — Fila v1 removida — ✅ corrigido

A fila v1 não era mais usada. Foram removidos os endpoints `/queue-management`, `/search`, `/paginated`, `/{id}/load` e `/contemplate`, os templates `queue_management.jte` e `queue_tabs_*.jte`, as consultas e os DTOs exclusivos (`ProcedureTypeTotalDTO`, `MedicalProceduresTotalDTO`). Junto saiu `MedicalSlotService.findAvailableSlots`, que não tinha chamadores. O carregamento v1 do modal também tinha um bug: enviava sempre `medicalSlotId = null`, e a contemplação falhava.

## 10. Limitações

- Nenhum teste de carga, JFR ou `EXPLAIN` foi executado. Exceto S1, S2, J2 e L2, que decorrem diretamente do código ou da configuração, os achados de desempenho são hipóteses a confirmar por medição.
- Templates JTE, SQL de schema/seed e infraestrutura (nginx, MySQL `my.cnf`) não foram revisados aqui.
- Segurança e LGPD estão em `AUDITORIA_TECNICA_LGPD_SEGURANCA.md`.
