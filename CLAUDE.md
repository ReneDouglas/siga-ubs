# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

SIGA-UBS is a Brazilian healthcare management system for Basic Health Units (UBS - Unidades Básicas de Saúde). It manages patients, medical appointments, specialties, medical procedures, and an automated contemplation/scheduling routine that assigns patients to available medical slots based on priority criteria. It is multi-tenant: each municipality (tenant) is resolved from the request subdomain.

## Build & Run Commands

**Backend (Maven + Spring Boot 4.0 / Spring Framework 7 / Hibernate 7, Java 25 — compilation target and Temurin 25 runtime):**
```bash
SPRING_PROFILES_ACTIVE=dev ./mvnw spring-boot:run   # Exactly one profile must be active: dev, prd or test
./mvnw clean package                               # Build JAR (output: target/sigaubs-0.0.1-SNAPSHOT-dev.jar)
./mvnw clean package -Pprecompile-jte              # Same, with precompiled JTE templates (used by Dockerfile.prd)
./mvnw test                                        # Run all tests (profile `test`, H2 in MySQL mode)
./mvnw test -Dtest=TestClassName                   # Run a single test class
```

There is no default profile: `ApplicationProfilePolicy` stops the startup unless exactly one of `dev`, `prd` or `test` is active. In dev, tenants are reached at `http://<slug>.localhost:8080` and the global admin area at `http://admin.localhost:8080`.

**Frontend (Tailwind CSS via PostCSS):**
```bash
npm run watch:postcss    # Watch mode - rebuilds CSS on changes (use during development)
npm run build:postcss    # One-time CSS build (minified)
```

Both the Spring Boot app and `npm run watch:postcss` need to run simultaneously during development.

## Database

MySQL on `localhost:3306/sigaubs`. Credentials come from `.env` (`SPRING_DATASOURCE_USERNAME` / `SPRING_DATASOURCE_PASSWORD`).
The schema source is `docker/mysql/01-schema.sql` and Hibernate runs with `ddl-auto=validate`, so every entity change needs a matching DDL change there. Development seed data lives in `docker/mysql/02-seed.sql`. Tests use H2 (`MODE=MySQL`) with `ddl-auto=create-drop`.

## Architecture

Base package: `br.com.tecsus.sigaubs`. Standard Spring MVC layered architecture with server-side rendered JTE templates:

- **`controllers/`** - Spring MVC controllers returning JTE views/fragments. The queue read endpoints (`/queue-management/v2/**`) intentionally have no `@PreAuthorize`; see the comments in `QueueController`.
- **`services/`** - Business logic with `@Transactional` boundaries; read methods use `@Transactional(readOnly = true)`. Expected failures are returned as `ResultadoOperacao<T>` instead of exceptions. `SystemUserService` also implements `UserDetailsService`.
- **`repositories/`** - Spring Data JPA repositories. Complex queries use a custom repository pattern: interface `FooRepositoryCustom` + implementation `repositories/Impl/FooRepositoryCustomImpl` using `EntityManager` directly (fragment implementations need their own `@Transactional`).
- **`entities/`** - JPA entities with explicit getters/setters (no Lombok). Tenant-scoped entities extend `TenantScopedEntity` (`@TenantId`): `Appointment`, `AppointmentStatusHistory`, `BasicHealthUnit`, `Contemplation`, `MedicalSlot`, `Patient`, `SystemUser`. `Specialty`, `MedicalProcedure`, `SystemRole`, `SystemAdmin`, `Tenant` and `SystemMaintenance` are global. `AttributeConverter`s: `SocialSituationAttrConverter`, `PriorityConverter`, `ProcedureTypeAttrConverter`, `AppointmentStatusConverter`, `YearMonthDateAttributeConverter`.
- **`dtos/`** - Java records for read projections; mutable `*CommandDTO` classes for form binding.
- **`enums/`** - Domain enumerations (`Priorities`, `AppointmentStatus`, `ProcedureType`, `Roles`, `SocialSituationRating`, etc.).
- **`security/`** - Spring Security 7 with form login, `DelegatingPasswordEncoder` (BCrypt) and roles (`ADMIN`, `SMS`, `ATENDENTE`, `ENFERMEIRO`, `ACS`, `USER`). `ROLE_ADMIN` belongs to the global `SystemAdmin`, which authenticates only on the admin host (`AdminUserDetailsService`); the tenant login (`SystemUserService`) never looks up admins. The other roles belong to tenant `SystemUser`s; inside a tenant, `SMS` is the role that sees every UBS. Sessions are stored with Spring Session JDBC, up to 3 concurrent sessions per user (`sigaubs.security.session.maximum-concurrent-sessions`). Manual contemplation requires reauthentication (`ReauthenticationService`). URL patterns are defined in `UrlPatternConfig`; the authenticated principal is accessed via `@AuthenticationPrincipal SystemUserDetails`.
- **`tenancy/`** - `TenantResolutionFilter` resolves the tenant from the subdomain and stores it in `TenantContextHolder` (a `ThreadLocal`, cleared in `finally`). Hibernate reads it through `TenantIdentifierResolver`.
- **`jobs/`** - `ContemplationScheduleV2` is the only scheduled job and delegates to `ContemplationScheduleService`, which processes each active tenant in its own transaction. A per-tenant lease (`ContemplationJobExecutionService`, table `contemplation_job_executions`) prevents duplicate runs. Cron: `schedule.cron.contemplation` (default: daily at midnight, `America/Sao_Paulo`). Retries via Spring Framework 7 `RetryTemplate` (4 attempts in total, 5s delay configurable via `schedule.contemplation.retry-delay`).
- **`utils/`** - Domain limits and policies (`PaginationPolicy`, `AutocompletePolicy`, `ContemplationLimits`, `MedicalSlotLimits`, `SpecialtyLimits`) and static helpers (`ValidationUtils`, `DocumentValidationUtils`, `TemplateUtils`, `LogValueSanitizer`).

**Frontend stack:** JTE + Tailwind CSS + HTMX/JavaScript. Templates in `src/main/jte`, grouped by feature module. Shared layout fragments are in `src/main/jte/fragments`. Controllers return full pages or partial JTE fragments for HTMX-style updates. HTML forms use PUT/DELETE via `spring.mvc.hiddenmethod.filter.enabled=true`. Visual conventions (colors, panels, forms, tables) are described in `AGENTS.md`.

## Key Domain Model

```
Tenant --(1:N)--> every tenant-scoped entity
Specialty --(1:N)--> MedicalProcedure (types: CONSULTA, EXAME, CIRURGIA)  [global catalog, maintained only by the global admin at /admin/specialty-management]
BasicHealthUnit --(1:N)--> Patient
BasicHealthUnit --(1:N)--> SystemUser
Patient --(1:N)--> Appointment --(N:1)--> MedicalProcedure
Appointment --(1:N)--> AppointmentStatusHistory
Appointment --(1:1)--> Contemplation --(N:1)--> MedicalSlot
MedicalSlot --(N:1)--> MedicalProcedure, BasicHealthUnit
```

## Contemplation Rules

The routine selects patients from the waiting queue ordered by these tiebreaker rules (in order):

1. Appointments older than 4 months (`MAIS_DE_QUATRO_MESES`, value=1), defined in `QueuePriorityPolicy`
2. Manual priority value (lower `Priorities.value` = higher priority: `URGENCIA=2`, `RETORNO=3`, `PRIORITARIO=4`, `ELETIVO=8`)
3. Patient age (older patients first, `birthDate ASC`) → `IDADE`
4. Social situation rating → `SITUACAO_SOCIAL`
5. Gender (Feminino before Masculino) → `SEXO`
6. Appointment request date (FIFO) → `DATA_DA_MARCACAO`

The `contemplatedBy` field on `Contemplation` records which rule was the deciding factor. Manual contemplations (by SMS) use `Priorities.ADMINISTRATIVO` (value=9).

Slot rules:
- Only slots of the current reference month can be consumed, both by the routine and by manual contemplation (`MedicalSlotService.findCurrentMonthSlot`).
- SMS may contemplate manually before the routine runs.
- A procedure can have several slot rows in the same month, because each batch registration creates a new row. The queue modal sums their balance and manual contemplation consumes the row with the largest balance.

## Important Configuration Notes

- `spring.jpa.open-in-view=false` — Entities must not be lazily loaded outside transactions. Use entity graphs, `JOIN FETCH` or DTOs.
- **Time:** use the injected `Clock` bean (`America/Sao_Paulo`) for business dates. Containers also set `-Duser.timezone=America/Sao_Paulo`. Do not use database date functions (`NOW()`, `CURDATE()`) in queries; pass the dates from Java.
- **`MedicalSlot.referenceMonth`** is a `YearMonth` mapped by `YearMonthDateAttributeConverter`. JPQL parameters compared to it must be `YearMonth`: Hibernate 7 rejects `LocalDate`.
- **Tenant and transactions:** the tenant is fixed when the Hibernate session opens. Code that switches `TenantContextHolder` must open its transaction after the switch (see `AdminSmsUserService` and `ContemplationScheduleService`, which use `TransactionTemplate`). Native queries must filter `tenant_id` explicitly. Integration tests that run the routine must not be `@Transactional` (see `ContemplationScheduleIntegrationTest`).
- Hibernate batch size is 50, but entities use `IDENTITY` ids, so inserts are not batched.
- HikariCP pool: max 40 connections, `READ_COMMITTED` isolation, auto-commit disabled, `useServerPrepStmts=false` (the `(:param IS NULL OR ...)` filters in `PatientRepositoryCustomImpl` rely on it).
- Caches: Caffeine with a 10-minute `expireAfterWrite`; tenant-dependent cache keys include the tenant id.
- Virtual threads enabled (`spring.threads.virtual.enabled=true`).
- Static resources (JS/CSS) use content-based versioning.
- Pending technical improvements are tracked in `docs/AUDITORIA_JAVA_SPRING_JPA.md`.

## Language

The codebase, commit messages, and comments are primarily in **Portuguese (Brazilian)**. Follow this convention.
