# ADR-0058: Eliminación de cuenta con verificación por correo, periodo de gracia y borrado por módulo

**Status:** Accepted (2026-12-18)
**Date:** 2026-12-17
**Deciders:** Dueño del producto (aprobado 2026-12-18)
**Contrato:** `docs/contracts/account-deletion.v1.openapi.yaml`
**Relacionados:** ADR-0038 (IP tras el BFF), ADR-0039 (auditoría asíncrona), ADR-0052 (portafolios), ADR-0055 (recuperación de contraseña), ADR-0056 (notificaciones), ADR-0057 (contrato de eventos)

## Context

### Lo que hay hoy

`DELETE /api/v1/users/me` (`UserController.deleteMe` → `UserService.deleteMe`) borra en el acto y en una sola transacción:

1. sesiones,
2. refresh tokens en Redis,
3. el `user_id` de la bitácora,
4. el usuario; los portafolios caen en cascada.

Problemas:

| # | Problema | Efecto |
|---|---|---|
| P1 | Basta un access token robado (15 min) para borrar la cuenta; no hay segundo factor ni prueba de acceso al buzón | Pérdida irreversible de datos por secuestro de sesión o XSS |
| P2 | Sin periodo de gracia ni cancelación | Un clic por error o un atacante no se puede deshacer |
| P3 | `transaction`, `user_auth_providers` y `user_roles` referencian `users(id)` **sin** `ON DELETE CASCADE` (`fk_transaction_user` y demás, `confdeltype = a`) | Una cuenta con transacciones o con Google vinculado probablemente no se puede borrar: la base rechaza el `DELETE`, y el `DataIntegrityViolationException` sale como 409 `REGISTRATION_CONFLICT`, el manejador que comparte con el registro. **No verificado con una petición real.** |
| P4 | El módulo `user` borra datos que pertenecen a otros módulos (cascada SQL hacia `portfolios`) | Rompe la frontera del monolito modular: `user` no debe conocer las tablas de `portfolio`, `transaction`, `statementimport`, `notification`, etc. |
| P5 | No se avisa por correo ni al pedir ni al terminar | El dueño legítimo no se entera si fue otra persona |
| P6 | El límite de borrado es por IP (2/h) | Detrás del BFF todos comparten la IP de Vercel (ADR-0038) |

### Referencia: el flujo de CoinMarketCap (capturas del 2026-12-17)

1. En *Account Security → Account Deletion*, "Request Account Deletion" explica que se borra todo y que la solicitud se procesa en hasta 21 días.
2. Un modal confirma: hay que escribir la frase "delete my account". Si no coincide, el botón no se habilita; escribir el correo no sirve.
3. Se envía al correo un código de 6 dígitos, con un botón alternativo "Click here to verify account". El destino aparece enmascarado (`p***rt@gmail.com`) y se puede reenviar tras una cuenta regresiva de unos 90 s.
4. Al verificar, llega el correo "Account Deletion Confirmation":
   - avisa que el borrado es permanente e irrecuperable;
   - incluye un "¿No solicitaste la eliminación de tu cuenta?" que manda a soporte.

Tomamos de ahí la frase escrita, el código más el enlace, el destino enmascarado, el reenvío con espera y el correo de confirmación con el aviso de "¿no fuiste tú?". Lo mejoramos en dos puntos:
- la cancelación es autoservicio con un enlace de un solo uso, no "contacta a soporte";
- el borrado lo ejecuta el sistema de forma automática y verificable, no un proceso manual de 21 días.

### Fuerzas

- **Ley (México, LFPDPPP):** el derecho de cancelación (ARCO) se cumple con un periodo de bloqueo y después la supresión. Retenemos solo lo que una obligación legal exija. Nosotros no somos el intermediario financiero ni emitimos CFDI: las transacciones son registros que el usuario capturó, no comprobantes fiscales nuestros. **Pendiente de validar con asesoría legal.**
- **Seguridad:** el acto más destructivo de la cuenta debe exigir prueba fuerte de identidad. Además ningún secreto puede viajar en eventos (ADR-0057 R1) y el rate limit no puede depender de la IP (ADR-0038).
- **Arquitectura:**
  - hexagonal y monolito modular verificable con ArchUnit y `ModulithVerificationTest`;
  - cada módulo borra sus propios datos;
  - los eventos son durables por el outbox de Modulith (ADR-0039).

## Decision

### D1. Máquina de estados de la cuenta

```
ACTIVE ──(pedir)──▶ CHALLENGE_SENT ──(código verificado)──▶ DELETION_PENDING ──(vence la gracia)──▶ ERASING ──(todos los módulos ok)──▶ ERASED
   ▲            (expira 15 min)                        │
   └─────────────────────────(enlace de cancelación → CANCELLED)
```

- Agregado `AccountDeletionRequest` en `user/domain/model`, con:
  - `id`, `userId`, `status`, `requestedAt`, `scheduledFor`;
  - `cancelledAt`, `completedAt`;
  - `channel` (`WEB`) y `locale`;
  - `version` (`@Version` para la concurrencia).
- `CHALLENGE_SENT` solo existe mientras el reto está vigente; si no se confirma en 15 min, expira y la cuenta sigue `ACTIVE`. `CANCELLED` es terminal; una solicitud nueva crea otro agregado.
- Las transiciones viven en el agregado (`request()`, `cancel()`, `startErasure()`, `markErased()`); el servicio de aplicación solo orquesta. Una transición inválida lanza `AccountDeletionStateException`, que sale como 409 `ACCOUNT_DELETION_INVALID_STATE`.
- **Periodo de gracia:** 14 días, configurable con `account.deletion.grace-period=P14D`.
- **Durante `DELETION_PENDING`:**
  - el login responde 403 `ACCOUNT_DELETION_PENDING`, con un `detail` genérico que indica revisar el correo;
  - la API autenticada responde 401, porque las sesiones ya se revocaron;
  - los datos siguen intactos.

### D2. Flujo para el usuario (tres pasos, tres correos)

| Paso | Frontend | Backend | Correo |
|---|---|---|---|
| 1. Pedir | Modal con advertencia y la frase escrita (`ELIMINAR MI CUENTA` / `DELETE MY ACCOUNT`). El botón solo se habilita si coincide. | `POST /api/v1/me/account/deletion` con body `{ "confirmation": "<frase>", "locale": "es" }`. El backend **vuelve a validar la frase** (no confiar en el cliente), genera un código de 6 dígitos más un token de enlace y responde 202 con `{ maskedEmail, resendAvailableInSeconds, expiresInSeconds }`. | **C1 "Código para eliminar tu cuenta"**: código y botón a `{frontend}/{locale}/account/delete/confirm?token=…`, más "Si no fuiste tú, cambia tu contraseña". |
| 2. Confirmar | Pantalla de 6 casillas con reenvío y cuenta regresiva, o clic en el botón del correo. | `POST /api/v1/me/account/deletion/confirm {code}` (autenticado) o `POST /api/v1/auth/account-deletion/confirm-link {token}` (público, abierto en otro dispositivo). Pasa a `DELETION_PENDING`, revoca todas las sesiones y refresh tokens y emite un token de cancelación. Responde 202 con `{ scheduledFor }`. | **C2 "Recibimos tu solicitud de eliminación"**: fecha exacta de borrado, qué se borra, botón "No fui yo / Cancelar eliminación" a `{frontend}/{locale}/account/delete/cancel?token=…` válido hasta `scheduledFor`. |
| 3. Borrar | — | Un job programado ejecuta el borrado al vencer la gracia (D4). | **C3 "Tu cuenta fue eliminada"**, sin enlaces. Se envía **antes** de suprimir el correo (D4 paso 4). |

- **Reenvío:** `POST /api/v1/me/account/deletion/resend` reemplaza el código y el token vigentes. La espera es de 60 s y crece en cada reenvío, hasta 3 por solicitud.
- **Cancelación:**
  - `POST /api/v1/auth/account-deletion/cancel {token}` es público. Responde 204, o 400 `ACCOUNT_DELETION_CANCEL_LINK_INVALID` con un solo error para inexistente, vencido o usado.
  - **No inicia sesión**: el usuario entra después con su contraseña o Google, igual que ADR-0057 1c.
  - Es POST y la página cancela solo al hacer clic, porque los antivirus de correo abren los enlaces.
  - Al cancelar se envía un aviso **C2c "Cancelaste la eliminación de tu cuenta"**, sin enlaces.
- **`DELETE /api/v1/users/me`:**
  - queda `@Deprecated`, con los encabezados `Deprecation: true` y `Link: </api/v1/me/account/deletion>; rel="successor-version"`;
  - deja de borrar en el acto y responde 409 `ACCOUNT_DELETION_REQUIRES_VERIFICATION`;
  - se retira cuando el frontend migre.

### D3. Prueba de identidad y secretos

- **Factor:** el código va al correo verificado, como en CMC y en ADR-0057.
  - Si `email_verified = false`, se responde 409 `EMAIL_NOT_VERIFIED`: primero hay que verificar el correo, para no mandar el código a un buzón ajeno.
  - Cuando exista 2FA, se pedirá además el TOTP (fuera de alcance; queda en el contrato como `secondFactor` opcional).
- **Código y token** reutilizan el patrón de `EmailVerificationCodeStore` en un almacén propio, `AccountDeletionChallengeStore`:
  - en Redis solo se guarda el HMAC con el `pepper` del proyecto;
  - llaves `auth:acctdel:code:{userId}` y `auth:acctdel:link:{hmac}`, TTL 15 min, 5 intentos;
  - al agotar los intentos se invalida el código; el canje es atómico con `GETDEL`;
  - el token de enlace debe coincidir con el vigente.
- **Token de cancelación:**
  - 32 bytes Base64 URL; solo su HMAC se guarda en `account_deletion_request.cancel_token_hash` (Postgres, porque dura toda la gracia y debe sobrevivir a Redis);
  - comparación en tiempo constante, un solo uso.
- **Los secretos nunca viajan en eventos** (ADR-0057 R1). C1 y C2 llevan secretos y se envían por la ruta segura (`SecureEmailSender`/`SecureNotificationSender`, ADR-0056 D1), desde el módulo `user`, después del commit. C3 no lleva secretos y puede salir por el listener del evento.
- **Límites por usuario, no por IP** (ADR-0038):
  - pedir: 3 por día por usuario;
  - confirmar: 5 intentos por código y 10 por hora por usuario;
  - enlace público: 5 por token cada 15 min, con un tope global de 300 por minuto.
  - Todos sobre `AbstractRequestRateLimiter` con la propiedad `security.account-deletion-*-rate-limit.enabled`, para poder apagarlos en las pruebas.
- **Respuestas uniformes:**
  - el enlace público nunca revela si la cuenta existe;
  - el `detail` es genérico y el cliente decide por `errorCode`.
- **Auditoría** (`AuditEventType`):
  - `ACCOUNT_DELETION_REQUESTED`, `ACCOUNT_DELETION_CODE_FAILED`, `ACCOUNT_DELETION_CONFIRMED`;
  - `ACCOUNT_DELETION_CANCELLED`, `ACCOUNT_ERASURE_COMPLETED`, `ACCOUNT_ERASURE_FAILED`;
  - todos con IP enmascarada y User-Agent, en éxito y en fracaso.

### D4. Borrado por módulo (saga coreografiada con registro de avance)

El módulo `user` **no** borra datos ajenos. El borrado sigue estos pasos:

1. **Arranque.** `AccountErasureScheduler` (`@Scheduled`, cada 15 min, con candado distribuido en Redis para no correr dos veces con varias instancias) toma las solicitudes `DELETION_PENDING` con `scheduledFor <= now`, en lotes. Cada una pasa a `ERASING` y publica, en la misma transacción, `AccountErasureStartedEvent(eventId, userId, requestId, occurredAt)`. Ese evento es durable por el outbox y no lleva PII.
2. **Cada módulo dueño borra lo suyo.** Escucha con `@ApplicationModuleListener` en `<modulo>/infrastructure/inbound/event`, llama a su propio puerto `EraseUserDataUseCase` (`application/port/in`) y es idempotente: borrar lo que no existe es éxito.

   | Módulo | Borra |
   |---|---|
   | `transaction` | transacciones, `dividend_detail`, llaves de idempotencia |
   | `portfolio` | portafolios, posiciones y caches del usuario |
   | `statementimport` | trabajos y archivos subidos |
   | `notification` | bandeja, preferencias, destinos |
   | `tax` | cálculos y saldos a favor del usuario |
   | `user` (al final) | sesiones, refresh tokens, `user_auth_providers`, `user_roles` |

3. **Registro de avance.** Al terminar, cada módulo publica `UserDataErasedEvent(eventId, userId, requestId, module)`. El módulo `user` lo registra en `account_erasure_step(request_id, module, status, erased_at)`; la llave única `(request_id, module)` hace idempotente la entrega "al menos una vez".
4. **Cierre.** Cuando están todos los módulos esperados (lista en `account.deletion.required-modules`), `user`:
   1. envía C3 por la ruta segura, porque necesita el correo;
   2. **anonimiza** la fila `users`: correo `deleted+{uuid}@invalid`, nombre vacío, `password_hash = null`, `status = ERASED`, `erased_at`;
   3. desliga la bitácora, como hoy;
   4. marca la solicitud `ERASED` y publica `AccountErasedEvent`.

   Se conserva una **lápida** sin PII (id y fechas) para que los outbox pendientes y las referencias tardías no fallen y para demostrar que se cumplió.
5. **Fallos.** Si un módulo no confirma en 24 h, el job reintenta publicando de nuevo el evento (los consumidores son idempotentes). Después de 3 reintentos, registra `ACCOUNT_ERASURE_FAILED` con `log.error("ADMIN_ALERT …")` y la solicitud queda en `ERASING` para revisión.

Las FK hacia `users(id)` de P3 se dejan **sin** cascada. Cada módulo borra antes de la anonimización y la fila `users` nunca se borra, así que la cascada SQL ya no es necesaria. La que tiene `portfolios` se quita en una migración nueva, porque es un acoplamiento oculto entre módulos.

### D5. Qué se borra, qué se conserva y por cuánto

| Dato | Destino | Motivo |
|---|---|---|
| Transacciones, portafolios, importaciones, notificaciones, cálculos fiscales | Se borran | Datos del usuario sin obligación legal nuestra de retenerlos (pendiente de validación legal) |
| Bitácora de seguridad (`audit_logs`) | Se conserva **sin `user_id`**, IP enmascarada, retención de 1 año | Investigar abuso y fraude; sin PII directa |
| Fila `users` | Lápida anonimizada | Integridad referencial e idempotencia |
| `account_deletion_request` | Se conserva sin PII | Evidencia del cumplimiento de la solicitud ARCO |
| Respaldos de la base | Caducan por su rotación normal (≤ 30 días) | No se editan respaldos; queda documentado en la política de privacidad |

### D6. Estructura hexagonal y reglas verificables

```
user/
├── api/events/                     # @NamedInterface: AccountErasureStartedEvent, AccountErasedEvent
├── application/
│   ├── dto/request|response/       # records: AccountDeletionRequest(confirmation, locale), …
│   ├── port/in/                    # RequestAccountDeletionUseCase, ConfirmAccountDeletionUseCase,
│   │                               # CancelAccountDeletionUseCase, RecordModuleErasureUseCase
│   ├── port/out/                   # AccountDeletionChallengeStore, SecureEmailSender, ClockPort
│   └── service/                    # AccountDeletionService, AccountErasureCoordinator,
│                                   # AccountDeletionEmailRenderer
├── domain/
│   ├── model/                      # AccountDeletionRequest (agregado), AccountDeletionStatus
│   ├── exception/                  # AccountDeletionStateException, …
│   └── repository/                 # AccountDeletionRequestRepository, AccountErasureStepRepository
└── infrastructure/
    ├── inbound/rest/               # AccountDeletionController (+ limitadores, problem handler)
    ├── inbound/event/              # UserDataErasedListener
    ├── inbound/scheduling/         # AccountErasureScheduler
    └── outbound/redis/             # RedisAccountDeletionChallengeStore

shared/api/events/UserDataErasedEvent   # lo publican todos los módulos; vive en shared para evitar ciclos

<modulo>/application/port/in/EraseUserDataUseCase
<modulo>/infrastructure/inbound/event/AccountErasureListener
```

Reglas nuevas en `architecture/` (ArchUnit) y en `ModulithVerificationTest`:

1. Ninguna clase fuera de `<modulo>` accede a `<modulo>.domain.repository` (ya se cubre en general; se añade un caso explícito para `EraseUserDataUseCase`).
2. Las clases `*Listener` de `infrastructure/inbound/event` dependen solo de `application.port.in`, nunca de `application.service`.
3. Ningún tipo de `api.events` ni de `shared.api.events` tiene campos llamados `*token*`, `*code*`, `*password*`, `*hash*` o `email`. Es una prueba ArchUnit con reflexión sobre los componentes del record y cumple ADR-0057 R1/R2.
4. Todo módulo que tenga tablas con `user_id` implementa `EraseUserDataUseCase`. Se verifica con una lista explícita en la prueba, que obliga a actualizarla al crear un módulo.
5. `AccountDeletionRequest` solo cambia de estado por sus métodos: no hay setters públicos de `status`.

### D7. Contrato y correos

- Contrato OpenAPI nuevo: `docs/contracts/account-deletion.v1.openapi.yaml`. Sustituye a `users-me-delete.v1.openapi.yaml`, que documentaba el comportamiento actual.
- **Plantillas C1, C2 y C3**, bilingües es/en (ADR-0057 D4):
  - HTML escapado con `HtmlUtils` y versión de texto plano;
  - asunto sin datos personales;
  - el pie de C1 y C2 dice "Si no fuiste tú…".
  - C2 muestra la fecha en la zona del usuario y también en UTC.

## Options Considered

### Opción A: borrado inmediato (lo de hoy, arreglando las FK con cascada)

| Dimensión | Evaluación |
|---|---|
| Complejidad | Baja |
| Seguridad | Mala: un token robado borra todo sin vuelta |
| Arquitectura | Mala: cascada SQL entre módulos, `user` conoce tablas ajenas |
| Cumplimiento | Débil: no hay evidencia ni aviso |

**Pros:** poco código, el usuario ve el efecto en el acto.
**Contras:** P1, P2, P4 y P5 siguen. La cascada hacia `transaction` borraría registros sin que su módulo lo sepa (caches, idempotencia, Redis).

### Opción B: verificación por correo + gracia + saga por módulo (**elegida**)

| Dimensión | Evaluación |
|---|---|
| Complejidad | Media-alta: agregado, job, eventos y un listener por módulo |
| Seguridad | Alta: prueba del buzón, cancelación por enlace, sesiones revocadas al confirmar |
| Escalabilidad | Buena: lotes, idempotencia y outbox; listo para `@Externalized` hacia un broker |
| Arquitectura | Cumple hexagonal y Modulith; verificable con ArchUnit |

**Pros:** reversible durante la gracia, cada módulo controla su borrado, hay evidencia auditable.
**Contras:** más piezas y un estado intermedio (`ERASING`) que hay que vigilar.

### Opción C: solicitud manual procesada por soporte (CMC, hasta 21 días)

| Dimensión | Evaluación |
|---|---|
| Complejidad | Baja en código, alta en operación |
| Seguridad | Media |
| Escalabilidad | Mala: depende de personas |

**Pros:** lo más simple de construir.
**Contras:** no hay equipo de soporte, es propenso a olvidos y no da evidencia automática.

## Trade-off Analysis

B cuesta más que A, pero A es irreversible ante un robo de sesión y además rompe la frontera entre módulos, que es justo lo que ArchUnit debe impedir. C traslada el costo a la operación sin ganar seguridad.

Sobre la gracia:
- 14 días equilibra dos cosas: dar margen para cancelar un borrado no deseado y no retener datos más de lo necesario.
- CMC usa 21 días con proceso manual; aquí el borrado es automático y el plazo es configurable.

## Consequences

- **Más fácil:**
  - borrar es seguro y reversible;
  - un módulo nuevo solo implementa `EraseUserDataUseCase` y la prueba lo exige;
  - el borrado deja evidencia para una solicitud ARCO.
- **Más difícil:**
  - hay estados intermedios que el login, el frontend y el soporte deben entender;
  - hay que vigilar las solicitudes atoradas en `ERASING`.
- **A revisar:**
  - asesoría legal sobre retención (D5);
  - pedir 2FA cuando exista;
  - pasar los eventos a un broker (ADR-0047 R10);
  - un recordatorio por correo 3 días antes de borrar (opcional, C2b).

## Action Items

1. [x] **F0 — corrección del flujo actual.** (2026-12-18, rama `fix/account-deletion-f0`: 409 `ACCOUNT_DELETION_BLOCKED`, `flush()` antes de revocar los refresh tokens para que un rechazo no deje la cuenta viva sin sesiones; `AccountDeletionBlockedIT`.) Respuesta de error propia para el conflicto de FK en el borrado, en lugar de `REGISTRATION_CONFLICT`. Prueba de integración que reproduce P3: borrar una cuenta con una transacción y otra con Google vinculado.
2. [x] **F1 — dominio y solicitud:** (2026-12-18, rama `fix/account-deletion-f0`; ver "Notas de implementación de F1".)
   - migración `account_deletion_request` y `account_erasure_step`, más la columna `users.status`;
   - agregado con sus transiciones y pruebas unitarias;
   - `AccountDeletionChallengeStore`;
   - endpoints pedir, confirmar, reenviar y cancelar, con sus limitadores;
   - correos C1 y C2;
   - bloqueo del login en `DELETION_PENDING`.
3. [x] **F2 — saga:** (2026-12-18, rama `fix/account-deletion-f0`; ver "Enmienda a D4" y "Notas de implementación de F2".)
   - `AccountErasureStartedEvent`, `UserDataErasedEvent` y `AccountErasedEvent`;
   - `EraseUserDataUseCase` y su listener en cada módulo;
   - el job con candado;
   - anonimización y correo C3;
   - migración que quita el `ON DELETE CASCADE` de `portfolios`.
4. [x] **F3 — retiro.** (2026-12-18) `DELETE /api/v1/users/me` responde siempre 409 `ACCOUNT_DELETION_REQUIRES_VERIFICATION` con `Deprecation: true` y `Link: </api/v1/me/account/deletion>; rel="successor-version"`; ya no borra. `UserService.deleteMe` se eliminó y `AccountDeletionBlockedIT` se retiró (el 409 `ACCOUNT_DELETION_BLOCKED` de F0 ya no es alcanzable por esta ruta; sigue cubierto en `UserServiceTest` para el borrado de admin). El endpoint se eliminará del todo cuando el frontend confirme que no queda ningún uso.
5. [ ] **Pruebas obligatorias:**
   - reglas ArchUnit de D6;
   - casos nuevos en `SensitiveRequestToStringRedactionUnitTest` y `AuthNoSecretsInLogsUnitTest`;
   - IT con contenedores del recorrido completo: pedir, confirmar, vencer la gracia (reloj inyectado), borrado de todos los módulos, lápida;
   - IT de cancelación y de reintento idempotente.
6. [ ] **Frontend:** modal con la frase escrita, pantalla de código con reenvío y destino enmascarado, páginas `confirm` y `cancel` que actúan solo con clic, y limpieza de sesión al confirmar.

## Notas de implementación de F1 (2026-12-18)

- **`CHALLENGE_SENT` no se persiste.** Vive solo en Redis (`auth:acctdel:code:{userId}`), con el idioma, los reenvíos usados, la hora del próximo reenvío y el vencimiento. El agregado `AccountDeletionRequest` nace ya en `DELETION_PENDING` al confirmar, así que una solicitud que nunca se confirma no deja filas.
- **`UserStatus`** (antes sin uso, con `SUSPENDED`/`DELETED`) pasa a ser el estado de la cuenta: `ACTIVE`, `DELETION_PENDING`, `ERASING`, `ERASED`, en la columna `users.status`.
- **Una sola solicitud abierta por usuario**, garantizada por el índice único parcial `uq_account_deletion_request_open`: dos confirmaciones simultáneas (código y enlace) no crean dos.
- **Después del commit:** la revocación de refresh tokens en Redis y el envío de C2 y C2c. Las sesiones de la base se cierran dentro de la transacción, así que el access token deja de servir al instante.
- **Login:** el 403 `ACCOUNT_DELETION_PENDING` sale después de validar la contraseña, para no revelar el estado a quien no la conoce. Google redirige a `/login?oauth_error=ACCOUNT_DELETION_PENDING`. `ERASING` y `ERASED` responden como credenciales inválidas.
- **Refresh (corrección posterior de seguridad):** `POST /tokens/refresh` también llama a `requireLoginAllowed` (403 `ACCOUNT_DELETION_PENDING` en gracia) y rechaza con 401 si la sesión de la base ya no está activa, revocando en ambos casos el token presentado. Así, si la revocación en Redis posterior al commit falla, la base sigue cerrando el paso.
- **Correos C1, C2 y C2c** son plantillas de ADR-0059 (`email-templates/emails/account-deletion-*.tsx`). Para usarlas, la rama fusiona `feature/email-templates-adr0059`.
- **Límites:** pedir 3/día por cuenta, confirmar 10/h por cuenta, y los dos enlaces públicos 5 por token cada 15 min con tope global de 300/min. Los reenvíos esperan 60, 120 y 240 s; antes de tiempo, o con los 3 agotados, responden 429 con `Retry-After`.
- **F3 hecha:** `DELETE /api/v1/users/me` ya no borra (ver F3).

## Enmienda a D4 (2026-12-18, F2): los módulos borran en secuencia, no en paralelo

**Hallazgo.** D4 suponía que los módulos podían borrar a la vez. No pueden. `transaction.portfolio_id` y `portfolio_entry.portfolio_id` apuntan a `portfolios`: si `portfolio` borra antes que `transaction`, la FK lo rechaza. Además, un trabajo de importación en curso puede crear transacciones nuevas mientras `transaction` ya terminó.

**Decisión.** `AccountErasureCoordinator` da el turno a **un módulo a la vez**, en el orden de `account.deletion.erasure-modules=statementimport,transaction,portfolio`:

1. `AccountErasureRequestedEvent(userId, requestId, module)` lleva el turno, y solo actúa el módulo nombrado.
2. `UserDataErasedEvent` lo confirma y el coordinador pasa al siguiente.
3. Cuando confirman todos, `user` borra lo suyo y deja la lápida.

La saga deja de ser coreografía pura y pasa a orquestación ligera. A cambio, el orden queda explícito en configuración y no en la casualidad de los hilos. Borrar una cuenta tarda unos segundos más, lo que no importa en un proceso que espera 14 días.

**Lo demás de D4 no cambia:** eventos por el outbox, idempotencia por `(request_id, module)`, reintento a las 24 h, alerta tras 3 reintentos y lápida sin PII.

## Notas de implementación de F2 (2026-12-18)

- **Eventos.**
  - `user/api/events/AccountErasureRequestedEvent` y `AccountErasedEvent` (sin named interface, porque `user` es un módulo abierto).
  - `shared/event/UserDataErasedEvent`.
  - Los tres implementan `DomainEvent`. Una regla ArchUnit impide campos `*token*`, `*code*`, `*password*`, `*hash*` o `email` en cualquier evento de dominio.
- **Módulos.** Cada uno tiene `application/port/in/EraseUserDataUseCase`, un servicio `*ErasureService` y `infrastructure/inbound/event/<Módulo>AccountErasureListener` (nombre único: Spring no admite dos beans `accountErasureListener`). Borran con `DELETE` masivo y publican la confirmación en la misma transacción.
  - `statementimport`: trabajos, con el archivo subido en la misma fila.
  - `transaction`: `dividend_detail` primero (no todas las bases tienen su cascada), luego llaves de idempotencia y transacciones.
  - `portfolio`: posiciones, llaves de idempotencia, portafolios (también los de borrado suave) y el historial `portfolio:equity:{userId}` en Redis.
  - `notification` y `tax` aún no tienen tablas con `user_id`. La prueba `AccountErasureArchitectureTest.MODULES_WITH_USER_DATA` obliga a sumarlos cuando las tengan.
- **Cierre en `user`.**
  - Borra sesiones y `user_auth_providers`, desliga la bitácora y anonimiza la fila con `User.anonymize`: usuario `deleted-{id}`, correo `deleted+{id}@invalid`, sin contraseña ni datos de perfil, sin roles, `status = ERASED`, `erased_at`.
  - Marca la solicitud `ERASED` y publica `AccountErasedEvent`.
  - La auditoría `ACCOUNT_ERASURE_COMPLETED` va **sin** `userId`.
  - Después del commit revoca los refresh tokens y envía C3 a la dirección leída antes de anonimizar. Así el correo no sale si la transacción se revierte.
- **Job.**
  - `AccountErasureScheduler` corre cada `PT15M` con el candado Redis `lock:account-erasure-job` (`SET NX PX` con dueño, liberado por Lua).
  - Arranca las solicitudes vencidas y reintenta las atoradas, cada solicitud en su propia transacción.
  - Se apaga con `account.deletion.erasure-scheduler.enabled=false`, como en las pruebas, que lo disparan a mano.
- **Reintentos.**
  - `dispatch_attempts` cuenta los turnos del módulo actual.
  - Con más de 3 reintentos, se registra `ACCOUNT_ERASURE_FAILED`, sale `log.error("ADMIN_ALERT …")` una sola vez (`alerted_at`) y la solicitud queda en `ERASING`.
  - Una confirmación repetida, tardía, de otro usuario o de un módulo desconocido se descarta.
- **Migración** `V2026_12_18_02__account_erasure_saga.sql`:
  - `users.erased_at`;
  - las columnas de despacho;
  - el índice de borrados en curso;
  - la FK de `portfolios` sin `ON DELETE CASCADE`.
- **Límite conocido.** Un registro de auditoría asíncrono (ADR-0039) que siga en el outbox al momento del cierre puede escribirse después con el `userId`. Es un identificador sin PII que ya no se resuelve a nadie. Si legal lo exige, se cierra con una segunda pasada de `detachUserFromAuditLogs` en `AccountErasedEvent`.

