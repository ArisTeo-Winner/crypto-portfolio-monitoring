# ADR-0039: Bitácora de auditoría asíncrona, inmutable y desacoplada por eventos

**Status:** Accepted (F1 implementada; F2–F4 pendientes)
**Date:** 2026-11-19
**Deciders:** Aristeo Ortiz (dueño del producto y del backend)
**Relacionados:** ADR-0038 (contexto de cliente: IP, dispositivo, sesión), ADR-0037 (resolución de IP), ADR-0024 (eventos entre módulos con `@TransactionalEventListener`)

## Context

La tabla `audit_logs` ya responde a casi todas las "5 W": `user_id` (quién), `event_type` + `description` (qué),
`event_timestamp` (cuándo) e `ip_address` + `user_agent` (dónde). Pero la forma en que se escribe hoy contradice
las tres reglas de oro (inmutabilidad, asincronía y desacoplamiento) y además tiene costos y errores medibles.

### Cómo funciona hoy

```
TransactionService (@Transactional, conexión #1 tomada)
  └─ transactionAuditPort.logCreateSuccess(...)
       └─ TransactionAuditAdapter (módulo transaction)  ──importa──▶ user.application.service.AuditLogService
            └─ AuditLogService.log(): extrae IP/UA del request (hilo actual)
                 └─ AuditLogPersistenceAdapter.persist()  @Transactional(REQUIRES_NEW)
                      ├─ suspende la transacción del negocio y pide la conexión #2 al pool
                      ├─ SELECT users.existsById(userId)
                      ├─ INSERT audit_logs
                      └─ COMMIT propio (flush de WAL independiente)
```

### Hallazgos

| # | Hallazgo | Consecuencia |
|---|---|---|
| H1 | **Síncrono en el hilo de la petición**: cada evento cuesta tomar una 2.ª conexión + `SELECT` + `INSERT` + `COMMIT` propio | El usuario espera la auditoría (estimado 3–10 ms por evento; un login o un refresh registran varios) |
| H2 | **`REQUIRES_NEW` con el pool en 10 conexiones** (`DB_POOL_MAX_SIZE:10`, `connection-timeout` 20 s) | Con 10 peticiones transaccionales concurrentes, cada una retiene su conexión y espera una 2.ª que nunca llega: todas se bloquean 20 s. El `try/catch` de `persist()` está **dentro** del método, pero la conexión se pide en el proxy **antes**, así que la excepción sube al negocio. En `TransactionService` el `catch` intenta entonces auditar el fallo (otros 20 s) y la operación del usuario falla. **La auditoría puede tumbar una compra o venta** |
| H3 | **Éxito registrado antes del commit del negocio** | `REQUIRES_NEW` confirma la fila de auditoría por su cuenta. Si después el commit del negocio falla (restricción en el flush, idempotencia, timeout), queda un `TRANSACTION_CREATE_SUCCESS` de algo que no ocurrió. En un reclamo del tipo "alguien vendió mis BTC", esa fila sería falsa |
| H4 | **No es inmutable**: `detachUserFromAuditLogs` hace `UPDATE audit_logs SET user_id = NULL` al borrar un usuario (por la FK `fk_audit_logs_user`). La entidad usa `@Data` (setters) | Se viola la regla 1 y, además, se pierde el "quién" de toda la historia de esa cuenta |
| H5 | **Fallo silencioso**: cualquier error al escribir queda en un `WARN` y la fila se pierde | No hay reintentos ni métrica: hoy no sabemos cuántos eventos se han perdido |
| H6 | **Acoplamiento entre módulos**: `transaction` importa `user.application.service.AuditLogService` y `user.domain.model.AuditEventType` | Viola la regla del CLAUDE.md (comunicación solo por puertos o eventos). Cada módulo nuevo que audite (portfolio, tax, statementimport) dependería de `user` |
| H7 | **"Cuándo" impreciso**: `event_timestamp = OffsetDateTime.now()` se toma al persistir | Si la escritura pasa a ser asíncrona sin corregir esto, la hora sería la de la escritura y no la del hecho |
| H8 | **"Contexto" incompleto**: el resultado va mezclado en el nombre (`*_SUCCESS` / `*_FAILED`); no hay `session_id`, `trace_id` ni `request_id`, ni datos estructurados (símbolo, cantidad, precio) | No se puede cruzar una fila con los logs de Render ni con la sesión o dispositivo que la originó (ADR-0038). `description` es texto libre e incluye `ex.getMessage()`, que puede filtrar datos |
| H9 | **"Dónde" incorrecto en los flujos del BFF** (hallazgo del ADR-0038) | Login y refresh registran la IP y el UA de Vercel (en local: `127.0.0.1` y UA vacío) |
| H10 | Cada tipo nuevo requiere migrar el `CHECK` de `event_type` | Fricción baja, pero hay que recordarlo en cada evento nuevo |

### Volumen esperado (supuestos)

El mayor productor es `TOKEN_REFRESH_SUCCESS` (cada 15 min por sesión activa). Con 100 usuarios, 2 sesiones cada uno
y ~16 h activas al día: unos 13 000 refresh/día, más logins y transacciones, para un total de ~15 000 filas/día
(~5.5 millones/año). Es poco para PostgreSQL con los índices actuales; el particionado solo tiene sentido más
adelante (F4).

## Requirements

**Funcionales**
- RF1. Cada evento responde a las 5 W: actor, acción + recurso, momento del hecho, IP + UA + sesión y resultado.
- RF2. Un éxito queda registrado **si y solo si** la operación del negocio se confirmó (sin falsos positivos ni pérdidas).
- RF3. Los fallos (login fallido, transacción rechazada) también se registran, aunque el negocio haya hecho rollback.
- RF4. Las filas nunca se actualizan ni se borran desde la aplicación.
- RF5. Cualquier módulo puede auditar sin depender del módulo `user`.

**No funcionales**
- RNF1. Costo en la petición: menos de 1 ms y **cero conexiones extra** del pool.
- RNF2. Si la auditoría falla o se satura, el negocio sigue funcionando (nunca bloquea ni tumba una operación).
- RNF3. Los éxitos de operaciones financieras sobreviven a un reinicio o despliegue de Render (sin pérdida).
- RNF4. Ningún token, contraseña ni hash entra a la bitácora (lo vigilan los tests existentes de secretos).
- RNF5. Se puede observar: eventos publicados, persistidos, fallidos y pendientes.

## Options Considered

### Option A: `@Async` simple (dispara y olvida, cola en memoria)

`AuditLogService.log()` captura el contexto y encola una tarea en un executor.

| Dimensión | Evaluación |
|---|---|
| Complejidad | Baja |
| Costo en la petición | ~microsegundos |
| Durabilidad | **Mala**: se pierde la cola en cada despliegue o reinicio de Render y al saturarse |
| Corrección (RF2) | **Mala**: se audita el éxito aunque el negocio haga rollback después |

**Pros:** trivial; ya existe el patrón (`assetIconExecutor`).
**Cons:** no cumple RF2 ni RNF3; mueve H3 a otro hilo pero no lo corrige.

### Option B: Insertar en la misma transacción del negocio (síncrono pero barato)

`@TransactionalEventListener(phase = BEFORE_COMMIT)` hace el `INSERT` en `audit_logs` con la misma conexión y el mismo commit.

| Dimensión | Evaluación |
|---|---|
| Complejidad | Baja |
| Costo en la petición | 1 `INSERT` (<1 ms), sin conexión extra ni commit extra |
| Durabilidad | Excelente: atómica con el negocio |
| Corrección (RF2) | Excelente para éxitos; **los fallos se pierden** (hacen rollback con el negocio) |

**Pros:** corrige H1, H2, H3 y H5 con muy poco código.
**Cons:** no es asíncrona (no cumple la regla 2 al pie de la letra); un problema en `audit_logs` (bloqueo, disco lleno) sí afecta al negocio; no permite añadir después otros consumidores (alertas de "nuevo inicio de sesión", detección de anomalías del ADR-0038, envío a un SIEM).

### Option C: Outbox transaccional con el *Event Publication Registry* de Spring Modulith ✅ (recomendada)

El negocio publica un `AuditEvent`. Modulith guarda la publicación en `event_publication` **dentro de la misma
transacción** (1 `INSERT`). Después del commit, un listener asíncrono la persiste en `audit_logs` y la marca como
completa. Si la app se cae entre una cosa y otra, la publicación queda incompleta y se reenvía al reiniciar.

| Dimensión | Evaluación |
|---|---|
| Complejidad | Media: una dependencia nueva (`spring-modulith-events-jdbc`, en el BOM 2.0.8 que ya usamos) y una tabla |
| Costo en la petición | 1 `INSERT` en `event_publication` (<1 ms), sin conexión extra ni commit extra |
| Durabilidad | Excelente: si el negocio se confirma, el evento también; se reintenta al reiniciar |
| Corrección (RF2) | Excelente: si el negocio hace rollback, la publicación desaparece con él |
| Escalabilidad | El mismo evento puede tener más consumidores (alertas, anomalías, SIEM) sin tocar al productor |
| Familiaridad | Alta: el proyecto ya usa Modulith y `@TransactionalEventListener` (ADR-0024) |

**Pros:** cumple las tres reglas de oro y RF2 a la vez; sin broker.
**Cons:** escritura doble (`event_publication` + `audit_logs`); la tabla `event_publication` necesita limpieza
(modo de completado `DELETE`); los eventos se serializan a JSON (hay que versionarlos); la fila de auditoría aparece
unos milisegundos después (los tests deben esperar con Awaitility).

### Option D: Broker externo (Redis Streams, Kafka) o servicio de logs externo

| Dimensión | Evaluación |
|---|---|
| Complejidad | Alta |
| Costo | Infraestructura extra (Kafka) o un plan de pago |
| Durabilidad | Buena, pero el envío no es atómico con la base de datos sin un outbox de todos modos |

**Pros:** escala a millones de eventos y varios servicios.
**Cons:** sobredimensionado para un monolito modular con ~15 000 eventos/día; sigue necesitando un outbox para ser
correcto; Redis ya es caché y fuente de verdad de los refresh tokens, no conviene cargarlo con datos de auditoría.

## Decision

**Option C**, con dos niveles según si existe una transacción de negocio que confirmar:

| Nivel | Eventos | Vía | Garantía |
|---|---|---|---|
| **Durable** | Éxitos que cambian estado: transacciones (compra, venta, dividendo, edición, borrado), login, logout, revocación de sesión, registro, cambio de contraseña | Outbox de Modulith → listener `@Async` después del commit | Sin pérdida y sin falsos positivos |
| **Best-effort** | Fallos (`*_FAILED`, `USER_REGISTER_CONFLICT`) y eventos sin transacción | Listener `@Async` en memoria, executor dedicado con `CallerRunsPolicy` | Contrapresión bajo saturación (nunca descarta); solo se pierde lo que estaba en cola si el proceso muere en ese instante |
| **Ruido** | `TOKEN_REFRESH_SUCCESS` | Best-effort (alto volumen, bajo valor individual) | Igual que arriba |

### Diseño

```
 Hilo de la petición (síncrono, <1 ms)                    Hilo audit-* (asíncrono)
┌─────────────────────────────────────────────┐        ┌───────────────────────────────────────┐
│ TransactionService @Transactional            │        │ AuditEventListener                    │
│   ... INSERT transactions ...                │        │  @Async("auditExecutor")              │
│   auditTrail.record(AuditEvent.success(...)) │        │  @TransactionalEventListener          │
│      │ captura AQUÍ: occurredAt, actor,      │ commit │   (AFTER_COMMIT)                      │
│      │ ClientContext (IP, UA, sessionId),    │───────▶│  → AuditLogWriter.insert()  (1 INSERT)│
│      │ traceId, requestId                    │        │  → Modulith marca la publicación      │
│      ▼                                       │        │    como completa (DELETE)             │
│ ApplicationEventPublisher.publishEvent(e)    │        └───────────────────────────────────────┘
│   └─ Modulith: INSERT event_publication      │                  ▲  reenvío al reiniciar
│      (misma conexión, mismo commit)          │                  │  publicaciones incompletas
└─────────────────────────────────────────────┘        ┌─────────┴─────────────────────────────┐
                                                        │ event_publication (outbox)            │
                                                        └───────────────────────────────────────┘
```

**1. El contexto se captura en el hilo de la petición, nunca en el listener.** En un hilo asíncrono
`RequestContextHolder` es `null`. El evento lleva una foto inmutable:

```java
// shared/event (módulo OPEN, igual que TransactionRegisteredEvent)
public record AuditEvent(
    UUID eventId,              // idempotencia: el listener ignora duplicados (reenvío tras caída)
    int schemaVersion,         // 1; el JSON del outbox debe poder leerse tras un despliegue
    Instant occurredAt,        // momento del HECHO (corrige H7), no de la escritura
    ActorType actorType,       // USER | SYSTEM | ADMIN (los schedulers auditan como SYSTEM)
    UUID actorId,              // nullable en login fallido de cuenta inexistente
    String action,             // TRANSACTION_CREATE, AUTH_LOGIN, SESSION_REVOKE...
    AuditOutcome outcome,      // SUCCESS | FAILURE | DENIED (corrige H8)
    String resourceType,       // "transaction", "session"...
    String resourceId,
    String description,        // legible, sin datos sensibles
    Map<String, String> metadata, // lista blanca: symbol, side, quantity, price, currency, reasonCode
    String ipAddress, String userAgent, UUID sessionId,   // de ClientContext (ADR-0038)
    String traceId, String requestId) {}
```

Hasta que exista `ClientContext` (ADR-0038), una fábrica `AuditEvents.capture(...)` reutiliza la extracción
actual de `AuditLogService` (regla del CLAUDE.md: un solo lugar), y el `traceId`/`requestId` se toman del MDC.

**2. Fachada sin cambios para quien llama (F1).** `AuditLogService.log(type, description, userId[, request])`
mantiene su firma: ahora arma el `AuditEvent` y lo publica, en vez de persistir. Los ~20 puntos de llamada
(`AuthService`, `TokenService`, `UserService`, `TransactionService` vía `TransactionAuditPort`) no se tocan en la
primera fase.

**3. Executor dedicado** en `AsyncConfig`, con el mismo criterio que `dividendProcessingExecutor`:

```java
@Bean(name = "auditExecutor")   // core 2, max 4, queue 2000, prefijo "audit-", CallerRunsPolicy
```

El MDC (`traceId`, `requestId`) se propaga al hilo con un `TaskDecorator` para que los logs del listener sigan
correlacionados.

**4. Escritor sin consultas extra.** `AuditLogWriter` hace un solo `INSERT` (sin `existsById`) en su propia
transacción corta; ya no hay transacción del negocio suspendida, así que una conexión por evento basta. El
listener es idempotente por `event_id` (`UNIQUE`; `ON CONFLICT DO NOTHING`).

**5. Inmutabilidad en tres capas.**
- Entidad: `@org.hibernate.annotations.Immutable`, sin `@Data` ni setters (`@Getter` + constructor/fábrica) y todas las columnas `updatable = false`.
- Base de datos: trigger `BEFORE UPDATE OR DELETE ON audit_logs ... RAISE EXCEPTION 'audit_logs is append-only'`. Se usa trigger y no solo `REVOKE`, porque en Render la app probablemente se conecta con el rol dueño de la tabla.
- Se elimina la FK a `users` y `detachUserFromAuditLogs`: `actor_id` pasa a ser un UUID histórico (la foto de quién fue), así que borrar un usuario ya no exige un `UPDATE` (corrige H4). La única excepción a "nunca borrar" es la **retención por particiones completas** (F4), que es una decisión de política y no de la aplicación.

**6. Esquema (migración Flyway, aditiva).**

```sql
ALTER TABLE audit_logs
  ADD COLUMN event_id       UUID,
  ADD COLUMN outcome        VARCHAR(10),   -- SUCCESS | FAILURE | DENIED
  ADD COLUMN actor_type     VARCHAR(10) NOT NULL DEFAULT 'USER',
  ADD COLUMN session_id     UUID,
  ADD COLUMN trace_id       VARCHAR(32),
  ADD COLUMN request_id     VARCHAR(64),
  ADD COLUMN resource_type  VARCHAR(40),
  ADD COLUMN resource_id    VARCHAR(64),
  ADD COLUMN metadata       JSONB,
  ADD COLUMN recorded_at    TIMESTAMPTZ NOT NULL DEFAULT now(),  -- hora de escritura; event_timestamp = hora del hecho
  ADD COLUMN schema_version SMALLINT NOT NULL DEFAULT 1;
-- backfill de outcome desde el sufijo del event_type de las filas viejas, ANTES de crear el trigger
-- UNIQUE (event_id); DROP CONSTRAINT fk_audit_logs_user; índice (session_id); CREATE TRIGGER append-only
```

Se conservan los valores actuales de `event_type` para no romper filas viejas ni consultas existentes.

**7. Seguridad de datos.** `metadata` se arma con una lista blanca de llaves; `description` deja de incluir
`ex.getMessage()` (se registra un `reasonCode` y el detalle va al log técnico con el `traceId`). Se amplían
`AuthNoSecretsInLogsUnitTest` y `SensitiveRequestToStringRedactionUnitTest` para cubrir `AuditEvent`.

**8. Nuevo módulo `audit` (F3).** El listener, el escritor, la entidad y el repositorio se mueven de `user` a
`com.mx.cryptomonitor.audit`. Los productores solo conocen `shared.event.AuditEvent` y `ApplicationEventPublisher`,
lo que elimina H6. `transaction` deja de importar clases de `user`. Se actualizan `AuditLoggingArchitectureTest` y
`ModulithVerificationTest`.

## Trade-off Analysis

- **C frente a B.** B es más simple y casi igual de rápida, pero no registra fallos (hacen rollback) y ata cualquier problema de `audit_logs` al negocio. C cuesta lo mismo en la petición (1 `INSERT` en la misma transacción) y añade asincronía real, reintentos y la posibilidad de tener más consumidores. La diferencia la pagamos con una dependencia y una tabla.
- **Durable frente a best-effort.** Llevar los fallos al outbox es imposible sin una transacción aparte (la del negocio hace rollback), y eso nos devolvería a H2. Se acepta que un fallo en cola pueda perderse si el proceso muere en ese milisegundo. Los intentos de login fallidos además ya los cuenta el rate limiter.
- **Asincronía frente a lectura inmediata.** La fila aparece milisegundos después del commit. Ninguna pantalla actual lee la auditoría en la misma petición, así que no afecta.
- **Quitar la FK frente a integridad referencial.** Se pierde la garantía de que `actor_id` exista en `users`. Pero eso es justo lo correcto en una bitácora: debe sobrevivir al borrado de la cuenta.

## Consequences

**Más fácil**
- Responder "¿quién vendió mis BTC?" con una fila confiable: solo existe si la venta se confirmó, trae sesión y dispositivo, y se cruza con los logs por `trace_id`.
- Añadir consumidores sin tocar a los productores: alertas de "nuevo inicio de sesión", anomalías (ADR-0038 fase 2), un SIEM.
- Auditar desde cualquier módulo sin depender de `user`.

**Más difícil**
- Los eventos son un contrato serializado: cambiar `AuditEvent` exige subir `schemaVersion` y mantener compatibilidad mientras haya publicaciones pendientes.
- Los tests de integración que verifican la auditoría deben esperar (Awaitility) en lugar de leer de inmediato.
- Corregir una fila mal escrita ya no es posible con un `UPDATE`: se registra un evento compensatorio.

**A revisar**
- Particionado mensual por `event_timestamp` y retención al superar ~5 millones de filas (F4). La retención de IP y UA (datos personales) la decide el usuario; se había propuesto 12 meses.
- Evidencia contra manipulación (un resumen hash diario firmado) si algún día hay requerimiento regulatorio.
- Una pantalla "Actividad de la cuenta" (`GET /api/v1/me/activity`) y una consulta de administración: fuera de alcance aquí.
- Mientras no se implemente el ADR-0038, el "dónde" de login y refresh sigue siendo la IP de Vercel (H9).

## Action Items

**F1 — Asíncrono y correcto (resuelve H1, H2, H3, H5, H7)** — implementada en `feature/async-audit-trail`
1. [x] Registro de Modulith con **JDBC** en vez de JPA: `spring-modulith-events-api/-core/-jackson/-jdbc` (sin el starter, para no arrastrar `apt` ni `moments`). JDBC trae el esquema oficial en el JAR: la migración `V2026_11_19_01` es copia literal del v2 para PostgreSQL, y los tests sin Flyway lo crean con `schema-initialization`. `completion-mode=delete` y `republish-outstanding-events-on-restart=true` (en tests, `false`).
2. [x] `shared.event.AuditEntry` (`schemaVersion`, `eventId`, `occurredAt`, actor, `eventType`, `outcome`, IP, UA, `traceId`, `requestId`) + `AuditOutcome`, y el contrato sellado `AuditTrailEvent` con dos tipos, `Durable` y `BestEffort`. Son dos tipos y no un campo porque el registro persiste por tipo de listener: si un solo tipo filtrara con `condition`, la publicación quedaría guardada y nunca completada. `ActorType`, la sesión y la metadata pasan a F2, junto con sus columnas.
3. [x] `auditExecutor` (2–4 hilos, cola de 2000, `CallerRunsPolicy`, espera hasta 15 s al apagarse) con un `TaskDecorator` que copia el MDC.
4. [x] `AuditLogService.log(...)` publica en vez de persistir, con la misma firma. `AuditEventType` declara `outcome()` y `durable()`. Listener `onDurable`: `AFTER_COMMIT` + `fallbackExecution` + `REQUIRES_NEW` en el hilo `audit-*` (pasa por el outbox y relanza si falla). Listener `onBestEffort`: `AFTER_COMPLETION` + `fallbackExecution` (no pasa por el outbox; si falla, solo cuenta y loggea).
5. [x] Escritor en `AuditLogPersistenceAdapter`: un `INSERT ... SELECT` con subconsulta de `users` (sin `existsById`; `user_id` queda en NULL si la cuenta ya no existe) y `WHERE NOT EXISTS` sobre `log_id = eventId`. Es idempotente sin lanzar una violación de PK, que en PostgreSQL abortaría la transacción donde el outbox marca la publicación como completada.
6. [~] Métricas `audit.events.persisted{tier}` y `audit.events.failed{tier}`. Pendientes: `published` y el gauge de publicaciones incompletas (consultaría la tabla en cada scrape de Prometheus; se decide junto con la gestión de logs).
7. [x] Tests: `AuditLogServiceTest`, `AuditEventTypeTest`, `AuditLogPersistenceAdapterTest`, `AuditTrailEventListenerTest` y `AsyncAuditTrailIT` (PostgreSQL real, 7 escenarios): commit → fila; rollback → sin fila ni publicación pendiente; fallo con rollback → fila; sin transacción → fila; actor inexistente → `user_id` NULL; escritura fallida → publicación pendiente → reenvío → exactamente una fila; 12 transacciones con pool de 5 → menos de 10 s.

**Efecto colateral de F1:** el registro de Modulith persiste **toda** publicación que tenga listeners `AFTER_COMMIT`, así que `TransactionRegisteredEvent`, `DividendDetectedEvent` y `MergerDetectedEvent` también pasan por el outbox. Los tres se publican dentro de una transacción, son records serializables y sus listeners atrapan sus excepciones (se completan siempre). Ganan reenvío tras una caída, y sus destinos ya son idempotentes.

**F2 — Inmutable y con las 5 W completas (resuelve H4, H8)**
8. [ ] Migración aditiva de columnas + backfill de `outcome` + quitar la FK + trigger append-only.
9. [ ] Entidad `@Immutable` sin setters; eliminar `detachUserFromAuditLogs` y su uso en `UserService.deleteById`/`deleteMe`.
10. [ ] `metadata` con lista blanca; `description` sin `ex.getMessage()`; ampliar los tests de secretos.
11. [ ] IT: `UPDATE`/`DELETE` sobre `audit_logs` lanzan excepción; borrar un usuario conserva su historia.

**F3 — Desacoplado (resuelve H6)**
12. [ ] Módulo `audit`; productores con `ApplicationEventPublisher` + `AuditEvent`; `TransactionAuditAdapter` deja de importar `user`.
13. [ ] Acciones de transacción con metadata estructurada (`side=SELL`, `symbol`, `quantity`, `price`, `currency`) para el caso "alguien vendió mis BTC".
14. [ ] Actualizar `AuditLoggingArchitectureTest`, `ModulithVerificationTest` y la sección de audit log del CLAUDE.md.

**F4 — Cuando el volumen lo pida**
15. [ ] Particionado mensual + retención por particiones según la política que decida el usuario.

**Dependencia:** el "dónde" correcto de login y refresh llega con el ADR-0038 (`ClientContext` + cabeceras firmadas del BFF). Este ADR solo consume ese contexto; no lo resuelve.
