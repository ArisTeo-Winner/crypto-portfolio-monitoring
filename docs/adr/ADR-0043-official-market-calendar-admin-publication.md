# ADR-0043: Publicación administrada del calendario oficial de la bolsa

**Status:** Accepted (2026-11-26) — F1 y F2 implementadas, sin commit
**Date:** 2026-11-26
**Deciders:** Aristeo Ortiz (dueño del producto y del backend)
**Relacionado:** ADR-0042 (calendario multi-fuente; este ADR detalla su D7 y la fuente `BMV_OFFICIAL`), ADR-0039 (auditoría asíncrona), ADR-0037/0038 (IP del cliente), ADR-0040 F4b (Londres)

## Context

ADR-0042 concilia varias fuentes de festivos. La de mayor autoridad para la BMV es su propio portal ("Días no laborables BMV"):
- se publica una vez al año, para el año siguiente;
- es la **lista completa** del año, así que un día hábil que no aparece significa que la bolsa abre;
- no tiene API: es una página HTML sin contrato.

Por eso una persona con rol de administrador tiene que capturarla en el sistema. La pregunta es **por qué canal**. El canal debe cumplir:

| Requisito | Por qué |
|---|---|
| R1. Validar antes de aplicar | Un festivo mal capturado mueve la última sesión, las gráficas y los cierres guardados |
| R2. Vista previa del impacto | El administrador debe ver qué cambia contra lo vigente y contra las demás fuentes antes de confirmar |
| R3. Auditoría de quién, qué, cuándo y desde dónde | Es un dato que altera resultados financieros mostrados al usuario |
| R4. Historial inmutable y reversible | Una corrección no borra la versión anterior |
| R5. Propagación inmediata | Al publicar, se invalidan los cachés del calendario (evento de ADR-0042 D5), sin redeploy |
| R6. Mínimo privilegio | Solo quien tenga el permiso específico; nadie necesita credenciales de la base de producción |
| R7. Escalable a otros mercados | El mismo flujo sirve para `US_EQUITY` y Londres (`XLON`) |

### Estado actual del código (verificado 2026-11-26)

| Pieza | Estado |
|---|---|
| Endpoints de administración | Existe el patrón `/api/v1/admin/**`: `CorporateActionAdminController`, protegido por URL con `hasRole("ADMIN")` en `SecurityConfig` |
| Permisos finos | `JwtUserDetailsService` ya convierte cada permiso del rol (`permission.getCode()`) en authority, y `@EnableMethodSecurity` está activo: `@PreAuthorize("hasAuthority('…')")` funciona sin infraestructura nueva |
| Auditoría | `AuditTrailEvent.Durable` (outbox de Modulith) en `shared.event`. El `eventType` está **restringido por un CHECK** en la tabla, así que un tipo nuevo exige migración Flyway |
| Auditoría de acciones de administración | **No existe**: hoy registrar una fusión no deja rastro de quién lo hizo |
| Interfaz de administración en el frontend | **No existe**: hoy se opera con Postman (`postman/`) |
| Limitadores | `AbstractRequestRateLimiter` + `RedisRateLimitStore` |
| IP del cliente | Se toma la primera de `X-Forwarded-For`, que es falsificable (hallazgo de ADR-0037, diseño en ADR-0038) |

## Decision

**API de administración propia (API-first), con publicaciones versionadas en borrador → publicada, auditoría durable y permiso específico.** La interfaz web de administración es una capa posterior sobre la misma API. Las migraciones Flyway quedan solo para el arranque inicial.

```
 Administrador
     │  (hoy: Postman · después: pantalla /admin en el frontend)
     ▼
 ┌────────────────────────────── backend ──────────────────────────────────┐
 │ SecurityFilterChain                                                     │
 │   JWT válido + sesión activa (JwtRequestFilter)                         │
 │   URL /api/v1/admin/market-calendars/** → hasRole(ADMIN)                │
 │   Limitador admin-calendar (Redis)                                      │
 │                                                                         │
 │ MarketCalendarAdminController            @PreAuthorize(permiso fino)    │
 │   └─► PublishOfficialCalendarUseCase  (marketdata/application)          │
 │         1. crear BORRADOR  → validar (dominio) → calcular diferencias   │
 │         2. publicar        → If-Match (versión) · regla de aprobador    │
 │              ├─ publicación anterior → SUPERSEDED                       │
 │              ├─ observaciones BMV_OFFICIAL (lista completa)             │
 │              ├─ MarketCalendarReconciler → market_holiday               │
 │              ├─ MarketCalendarChangedEvent → cachés                     │
 │              └─ AuditTrailEvent.Durable (outbox, misma transacción)     │
 └─────────────────────────────────────────────────────────────────────────┘
```

### D1. Modelo de datos: publicaciones inmutables y versionadas

```sql
CREATE TABLE market_calendar_publication (
  id                 UUID PRIMARY KEY,
  market             VARCHAR(16)  NOT NULL,            -- MX_BMV, US_EQUITY, ...
  calendar_year      SMALLINT     NOT NULL,
  version            INTEGER      NOT NULL,            -- 1, 2, 3... por (market, year)
  status             VARCHAR(16)  NOT NULL,            -- DRAFT | PUBLISHED | SUPERSEDED | WITHDRAWN | DISCARDED
  source_url         VARCHAR(512) NOT NULL,
  source_captured_at DATE         NOT NULL,
  evidence_sha256    CHAR(64),                         -- huella opcional de la captura/PDF guardado aparte
  notes              VARCHAR(500),
  created_by         UUID         NOT NULL,
  created_at         TIMESTAMPTZ  NOT NULL,
  published_by       UUID,
  published_at       TIMESTAMPTZ,
  supersedes_id      UUID REFERENCES market_calendar_publication(id),
  row_version        BIGINT       NOT NULL,            -- bloqueo optimista (ETag)
  UNIQUE (market, calendar_year, version)
);
-- Solo una publicación vigente por mercado y año.
CREATE UNIQUE INDEX ux_mcp_one_published
  ON market_calendar_publication (market, calendar_year) WHERE status = 'PUBLISHED';

CREATE TABLE market_calendar_publication_day (
  publication_id UUID         NOT NULL REFERENCES market_calendar_publication(id),
  holiday_date   DATE         NOT NULL,
  name           VARCHAR(120) NOT NULL,
  early_close    TIME,                                 -- medio día (EUA); NULL = cierre total
  PRIMARY KEY (publication_id, holiday_date)
);
```

- Las filas `PUBLISHED`, `SUPERSEDED` y `WITHDRAWN` **nunca se modifican ni se borran**. Para corregir se publica una versión nueva, y la anterior pasa a `SUPERSEDED` (único cambio permitido, por la máquina de estados).
- Un `DRAFT` es editable y se puede descartar (`DISCARDED`). Así la vista previa que ve quien aprueba es exactamente lo que se aplicará.
- Al publicar, los días se copian como observaciones `BMV_OFFICIAL` en `market_holiday_observation` (ADR-0042 D2), marcadas como lista completa: cada día hábil del año que no aparece se toma como `OPEN`.

### D2. Ajustes de un solo día (cierres extraordinarios)

```sql
CREATE TABLE market_calendar_override (
  id            UUID PRIMARY KEY,
  market        VARCHAR(16)  NOT NULL,
  override_date DATE         NOT NULL,
  verdict       VARCHAR(16)  NOT NULL,                 -- CLOSED | OPEN | EARLY_CLOSE
  early_close   TIME,
  reason        VARCHAR(500) NOT NULL,
  evidence_url  VARCHAR(512) NOT NULL,                 -- comunicado de la bolsa
  status        VARCHAR(16)  NOT NULL,                 -- ACTIVE | REVOKED
  created_by    UUID NOT NULL, created_at TIMESTAMPTZ NOT NULL,
  revoked_by    UUID,          revoked_at TIMESTAMPTZ
);
CREATE UNIQUE INDEX ux_mco_active ON market_calendar_override (market, override_date) WHERE status = 'ACTIVE';
```

Es la prioridad 1 de la conciliación (ADR-0042 R1). Separarlo de la publicación anual deja claro qué vino del calendario oficial y qué fue una excepción.

### D3. Contrato REST

Recurso: `/api/v1/admin/market-calendars/{market}`. Errores en RFC 9457 (`application/problem+json`).

| Método y ruta | Qué hace | Seguridad adicional |
|---|---|---|
| `GET  /years/{year}` | Estado del año: publicación vigente, fuentes, disputas, cobertura | `MARKET_CALENDAR_READ` |
| `POST /years/{year}/publications` | Crea un **borrador** y devuelve la vista previa | `MARKET_CALENDAR_WRITE`, `Idempotency-Key` obligatorio |
| `PUT  /publications/{id}` | Edita un borrador | `MARKET_CALENDAR_WRITE`, `If-Match` |
| `GET  /publications/{id}` | Borrador o versión con su vista previa / diferencias | `MARKET_CALENDAR_READ` |
| `POST /publications/{id}/publish` | Publica: aplica, concilia, emite evento y auditoría | `MARKET_CALENDAR_PUBLISH`, `If-Match`, regla de aprobador (D5) |
| `POST /publications/{id}/withdraw` | Retira la vigente sin reemplazo (vuelve a mandar el voto automático) | `MARKET_CALENDAR_PUBLISH`, `If-Match`, `reason` obligatorio |
| `DELETE /publications/{id}` | Descarta un borrador (solo `DRAFT`) | `MARKET_CALENDAR_WRITE` |
| `POST /overrides` · `POST /overrides/{id}/revoke` | Ajuste de un día / revocarlo | `MARKET_CALENDAR_PUBLISH`, `Idempotency-Key` |

Cuerpo de un borrador:

```json
{
  "sourceUrl": "https://www.bmv.com.mx/...",
  "sourceCapturedAt": "2026-12-03",
  "evidenceSha256": null,
  "notes": "Calendario 2027 publicado por la BMV",
  "holidays": [
    { "date": "2027-01-01", "name": "Año Nuevo" },
    { "date": "2027-02-01", "name": "Conmemoración del 5 de febrero" }
  ]
}
```

Vista previa que devuelve:

```json
{
  "publicationId": "…", "status": "DRAFT", "version": 3, "etag": "\"7\"",
  "summary": { "holidays": 11, "weekdayClosures": 10, "weekendNoEffect": ["2027-12-12"] },
  "againstCurrent":  { "added": ["2027-11-02"], "removed": [], "renamed": [] },
  "againstWitnesses": [
    { "source": "BMV_RULES", "agree": 10, "onlyInPublication": [], "onlyInSource": [] },
    { "source": "FMP",       "agree": 0,  "note": "sin datos de 2027 todavía" }
  ],
  "warnings": ["FMP no tiene 2027; la publicación quedará como única fuente externa"]
}
```

`ETag`/`If-Match` evita que dos administradores se pisen. `Idempotency-Key` evita que un reintento de red cree dos borradores.

### D4. Validación de dominio (agregado `OfficialCalendarPublication`)

| Regla | Respuesta si falla |
|---|---|
| Todas las fechas pertenecen a `{year}` | 422, con las fechas fuera de rango |
| Sin fechas repetidas | 422 |
| Entre 1 y 40 días por año | 422 (protege contra cargas basura) |
| Para `MX_BMV` no se admite `early_close` (la BMV no tiene medio día) | 422 |
| Fechas en fin de semana | Se aceptan y se reportan como `weekendNoEffect` |
| `name`: 1–120 caracteres, letras, números, espacios y `.,'-()` | 422 (impide HTML/script almacenado que luego pinte la pantalla de administración) |
| `sourceUrl`: `https` y dominio en lista permitida por mercado (`bmv.com.mx` para `MX_BMV`) | 422. El backend **nunca descarga** esa URL: solo la guarda como referencia, así que no hay superficie SSRF |
| `{year}` entre el año actual −1 y +2 | 422. Fechas más antiguas van por ajuste de día con evidencia |
| Campos desconocidos en el JSON | 400 (`FAIL_ON_UNKNOWN_PROPERTIES` en este DTO) |
| Transiciones válidas: DRAFT→PUBLISHED/DISCARDED, PUBLISHED→SUPERSEDED/WITHDRAWN | 409 |

### D5. Seguridad

| Control | Implementación |
|---|---|
| Autenticación | JWT de acceso (15 min) con `session_id`; `JwtRequestFilter` exige sesión activa en BD. Sin API keys estáticas ni secretos compartidos |
| Autorización en dos capas | URL: `/api/v1/admin/market-calendars/**` → `hasRole("ADMIN")` en `SecurityConfig`. Método: `@PreAuthorize("hasAuthority('MARKET_CALENDAR_PUBLISH')")` etc. Si alguien olvida una, la otra protege |
| Mínimo privilegio | Tres permisos: `MARKET_CALENDAR_READ`, `MARKET_CALENDAR_WRITE` (borradores), `MARKET_CALENDAR_PUBLISH` (aplicar). Se asignan al rol con la administración de roles existente (`/api/v1/roles/**`) |
| Cuatro ojos (maker-checker) | `market-calendar.publication.require-second-approver` (por defecto `false` porque hoy hay un solo administrador). Con `true`: `published_by ≠ created_by`, si no 403. Se activa en cuanto haya dos administradores, sin cambiar código |
| Integridad concurrente | `If-Match` + `row_version`; índice parcial único que garantiza una sola vigente |
| Idempotencia | `Idempotency-Key` guardada 24 h en Redis por usuario y ruta |
| Limitador | `AdminCalendarRateLimiter extends AbstractRequestRateLimiter`: 20 escrituras/min por usuario; `security.admin-calendar-rate-limit.enabled` para tests |
| Auditoría | `AuditTrailEvent.Durable` en la misma transacción (outbox). Tipos nuevos: `MARKET_CALENDAR_DRAFT_CREATED`, `MARKET_CALENDAR_PUBLISHED`, `MARKET_CALENDAR_WITHDRAWN`, `MARKET_CALENDAR_OVERRIDE_CREATED`, `MARKET_CALENDAR_OVERRIDE_REVOKED` (durables), `MARKET_CALENDAR_ACTION_DENIED` (best-effort, 403/422). Migración del CHECK de `audit_log`. La descripción lleva mercado, año, versión y diferencias, nunca el token |
| Errores | `ProblemDetail`; 401/403 por `JwtAuthenticationEntryPoint` y `CustomAccessDeniedHandler`. Sin trazas internas en la respuesta |
| Datos sensibles | El cuerpo no contiene secretos. Los logs registran ids y conteos, no el JSON completo |
| CSRF / CORS | API sin estado con bearer (CSRF no aplica); CORS desde `${app.frontend-base-url}` |
| Exposición | En producción, `/api/v1/admin/**` no se enruta por el BFF público; solo se llama directo con token de administrador (o, a futuro, por una pantalla `/admin` que reenvíe con el token del usuario) |
| Pendiente heredado | La IP de auditoría sigue siendo falsificable hasta implementar ADR-0038; el actor (`actorId`), en cambio, sale del JWT y es confiable |

### D6. Ubicación en la arquitectura

- **Módulo `marketdata`** (dueño del calendario). Nada nuevo en otros módulos:
  - `infrastructure/inbound/rest/admin/MarketCalendarAdminController`;
  - `application/port/in/PublishOfficialCalendarUseCase`, `ManageCalendarOverrideUseCase`;
  - `application/service/OfficialCalendarPublicationService`;
  - `domain/model/OfficialCalendarPublication` (agregado con la máquina de estados y las reglas de D4).
- **Auditoría**: se publica `AuditTrailEvent` de `shared.event`, igual que `TransactionAuditAdapter`. No se importa nada interno del módulo `user`.
- **DTOs** como `record` inmutables con Bean Validation. **MapStruct** para entidad ↔ respuesta.

### D7. Recordatorio y observabilidad

- Job diario a partir del 1 de diciembre: si `MX_BMV` no tiene publicación `PUBLISHED` del año siguiente, se registra `WARN` y `marketdata.calendar.official.missing{market="MX_BMV",year=…}` vale 1. El sistema sigue funcionando con el voto automático (festivos `PROVISIONAL`).
- Métricas: `marketdata.calendar.publication.published` (contador), `marketdata.calendar.override.active` (gauge).

## Options Considered

### A. Variable de entorno (por ejemplo `BMV_HOLIDAYS_2027=2027-01-01,2027-02-01,...`)
| Dimensión | Evaluación |
|---|---|
| Complejidad | Baja al principio |
| Seguridad | Mala: quien cambia variables en Render no queda registrado como "quien cambió el calendario"; mezcla configuración con datos de negocio |
| Propagación | Requiere reinicio o redeploy |
| Validación / vista previa | Ninguna: un error de captura se descubre en producción |
| Escalabilidad | Una variable por mercado y año; inmanejable |

**Descartada.** Una variable de entorno es para configuración y secretos, no para datos que cambian por un hecho de negocio.

### B. Escribir directo en la base de datos (SQL a mano)
| Dimensión | Evaluación |
|---|---|
| Complejidad | Baja |
| Seguridad | La peor: exige que una persona tenga credenciales de escritura de la base de producción |
| Validación / conciliación | Se saltan el dominio, el conciliador y el evento: los cachés quedan desactualizados |
| Auditoría | Ninguna a nivel aplicación |

**Descartada.** Rompe R1, R3, R5 y R6.

### C. Archivo versionado en el repositorio o migración Flyway (GitOps)
| Dimensión | Evaluación |
|---|---|
| Complejidad | Baja |
| Seguridad | Buena: revisión por PR (cuatro ojos), historial de git |
| Propagación | Requiere build y deploy para un cambio de datos |
| Corrección | Una migración aplicada no se puede editar (checksum de Flyway); hay que apilar otra |
| Escalabilidad | Acopla el ritmo de los datos al ritmo de los releases |

**Se conserva solo como arranque**: las migraciones de 2026/2027 existentes se quedan como semilla inicial. No es el canal de operación.

### D. API de administración con publicaciones versionadas (elegida)
| Dimensión | Evaluación |
|---|---|
| Complejidad | Media: un agregado, dos tablas, un controlador, permisos y auditoría |
| Seguridad | La mejor: JWT + sesión, dos capas de autorización, permiso fino, cuatro ojos configurable, auditoría durable |
| Propagación | Inmediata, por evento |
| Validación / vista previa | Completa y persistida en el borrador |
| Escalabilidad | Mismo flujo para cualquier mercado; nuevos administradores con solo asignar permisos |

### E. Pantalla de administración en el frontend
No es alternativa a D sino una **capa sobre D**: pantalla `/admin/market-calendar` con captura en tabla, vista de diferencias y botón "Publicar", llamando a la misma API. Se pospone porque hoy hay un solo administrador y Postman cubre la operación. Construirla antes que la API obligaría a duplicar las validaciones en el navegador.

## Trade-off Analysis

- **D contra C**: C da revisión por PR gratis, pero ata un dato anual al ciclo de despliegue y no permite corregir rápido. D da la misma garantía de cuatro ojos (configurable) sin redeploy y con vista previa calculada contra las demás fuentes, que un PR no puede mostrar.
- **Borrador + publicar contra un `PUT ?dryRun=true`** (el esquema esbozado en ADR-0042 D7): con `dryRun` la vista previa no se guarda, así que quien aprueba no puede revisar exactamente lo que verá aplicado, y el cuatro ojos no tiene donde apoyarse. El borrador lo resuelve a cambio de una tabla y un estado más. **Este ADR reemplaza ese esbozo.**
- **Permiso fino contra solo `ROLE_ADMIN`**: tres permisos agregan configuración, pero permiten que alguien prepare borradores sin poder aplicarlos. La infraestructura ya existe (`permission.getCode()` como authority).
- **Cuatro ojos apagado por defecto**: con un solo administrador, encenderlo bloquearía la operación. Queda como interruptor, no como deuda de código.

## Consequences

**Más fácil:**
- Cargar el calendario oficial en minutos, sin deploy ni acceso a la base.
- Saber siempre qué versión rige, quién la publicó, desde dónde y con qué evidencia.
- Corregir con una versión nueva sin perder la anterior.
- Sumar Londres o EUA con el mismo flujo.
- Primer endpoint de administración con auditoría: queda como molde para auditar también `CorporateActionAdminController`.

**Más difícil / costo:**
- Dos tablas nuevas, una más para ajustes y una migración del CHECK de auditoría.
- Tres permisos que hay que asignar al rol de administrador en cada entorno.
- El administrador tiene que acordarse cada diciembre; lo mitiga el recordatorio de D7.

**A revisar después:**
- Autenticación reforzada (MFA o reautenticación) para `publish` cuando el sistema la tenga.
- Activar cuatro ojos al haber un segundo administrador.
- Pantalla `/admin` en el frontend (opción E).
- IP confiable en auditoría (ADR-0038).

## Action Items

**F1. Publicación anual (núcleo)** — implementada 2026-11-26 (ADR-0042 F2)
1. [x] Migración `V2026_11_26_02`: tablas de publicación, días y ajustes, índices parciales, CHECK de `audit_logs` con los tipos nuevos.
   - Los permisos `MARKET_CALENDAR_READ/WRITE/PUBLISH` los crea y otorga a `ROLE_ADMIN` el `SecurityInitializer` al arrancar, no la migración: el inicializador solo siembra permisos cuando la tabla está vacía, y una migración que insertara permisos en una base nueva le impediría sembrar los demás.
2. [x] Agregado `MarketCalendarPublicationEntity` (máquina de estados) + `OfficialCalendarRules` (reglas de D4), con pruebas unitarias.
3. [x] `OfficialCalendarPublicationService` + `OfficialCalendarPreview`: borrador, vista previa, publicar (observaciones `BMV_OFFICIAL`, conciliación y auditoría en una transacción), retirar y descartar.
4. [x] `MarketCalendarAdminController` + `SecurityConfig` + `@PreAuthorize`; ETag/`If-Match` (428 si falta, 412 si no coincide); `Idempotency-Key`.
5. [x] `AdminCalendarRateLimiter` (`security.admin-calendar-rate-limit.*`).
6. [x] Pruebas:
   - unitarias de reglas, ciclo de vida y servicios;
   - `MarketCalendarAdminSecurityTest`, con el filtro de seguridad real (401, 403 por rol y por permiso, 400, 412, 422, 428);
   - `MarketCalendarAdminPublicationIT`, con Postgres y Redis reales, **Flyway y `ddl-auto=validate`** como en producción. Recorre borrador (con idempotencia), 412, publicación (año completo, evidencia `BMV_OFFICIAL`, caché invalidado al momento), reemplazo (v1 `SUPERSEDED`), ajuste de un día y su revocación, retiro, y filas de `audit_logs` con el administrador como actor. También comprueba que el índice parcial de la base rechaza dos versiones publicadas del mismo año, y que un usuario normal recibe 403.
7. [x] Swagger en el controlador y colección `postman/CryptoPortfolio_MarketCalendarAdmin.postman_collection.json` (incluye el calendario 2026 del portal).

**F2. Ajustes de un día y recordatorio** — implementada 2026-11-26
8. [x] `market_calendar_override` + endpoints + auditoría (observación `MANUAL`, R1).
9. [x] `OfficialCalendarReminderService` (diario en diciembre) y métricas de D7.

**Diferencias con el diseño original (decididas al implementar):**

| Diseño | Implementado | Por qué |
|---|---|---|
| `Idempotency-Key` en Redis 24 h | Columna `idempotency_key` con `UNIQUE (created_by, idempotency_key)` en la propia publicación o ajuste | Durable, sin otra infraestructura, y la base garantiza la unicidad aunque haya dos peticiones a la vez |
| Tipo de auditoría `MARKET_CALENDAR_ACTION_DENIED` | `MARKET_CALENDAR_ACTION_FAILED` | Convención existente (`AuditEventTypeTest`): los fallos terminan en `_FAILED` |
| Limitador de 20 escrituras/min por usuario | Por IP (resolvedor común de los limitadores) | Reutiliza la infraestructura existente; hereda el hallazgo de ADR-0037 sobre `X-Forwarded-For` |
| Rechazar campos desconocidos en el JSON | No implementado | Spring Boot desactiva `FAIL_ON_UNKNOWN_PROPERTIES` de forma global; queda pendiente un mecanismo por DTO |
| Cualquier mercado | Solo `MX_BMV` es publicable | `BMV_OFFICIAL` es la única fuente oficial del modelo; EUA y Londres requieren su propia fuente |
| Evento que invalida cachés al publicar | Hecho en ADR-0042 F3 | `MarketCalendarChangedEvent` descarta el caché del mercado después del commit |

**F3. Operación avanzada (cuando haga falta)**
10. [ ] Activar `require-second-approver` al haber dos administradores.
11. [ ] Pantalla `/admin/market-calendar` en el frontend sobre esta API.
12. [ ] Publicar `XLON` cuando entre Londres (ADR-0040 F4b).

Dependencia: F1 de este ADR necesita la tabla de observaciones y el conciliador de ADR-0042 F1. Puede implementarse en paralelo si, mientras tanto, publicar escribe directo en `market_holiday` detrás del mismo puerto.
