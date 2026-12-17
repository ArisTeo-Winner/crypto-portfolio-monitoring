# ADR-0057: Contrato de eventos de dominio para notificaciones (seguridad de cuenta y portafolio)

**Status:** Accepted (2026-12-16, parte de seguridad implementada: action items 1–4)
**Date:** 2026-12-16
**Deciders:** Aristeo Ortiz (dueño de producto y arquitectura)
**Módulos afectados:** `user`, `marketdata`, `portfolio` (puerto de consulta, v2), `shared`; consumidor `notification` (ADR-0056)
**Relacionados:** ADR-0055 (reset), ADR-0056 (notificaciones), ADR-0039 (outbox Modulith), ADR-0047 D0/R10 (eventos y `@Externalized`), ADR-0038 (dispositivos y sesiones), ADR-0011/0014 (splits y corporate actions)

## Context

Se quieren cinco avisos que se disparan desde eventos de `ApplicationEventPublisher`, para conectarlos hoy en el monolito y que sigan sirviendo cuando un consumidor salga a Kafka o RabbitMQ:

| # | Evento propuesto | Momento | Estilo de referencia |
|---|---|---|---|
| 1 | `UserRegisteredEvent` | Alta de cuenta: bienvenida + código de verificación de 6 dígitos | — |
| 2 | `PasswordResetRequestedEvent` | "¿Olvidaste tu contraseña?" | M2 |
| 3 | `PasswordChangedEvent` | Contraseña cambiada (por reset o desde el perfil) | Actinver |
| 4 | `NewLoginDetectedEvent` | Inicio de sesión desde navegador o IP nuevos | GBM / Bybit |
| 5 | `SplitAdjustedEvent`, `PriceAlertTriggeredEvent` | Split aplicado a una posición; precio objetivo alcanzado | — |

Hoy: el outbox de Modulith está activo (`event_publication`, se reintenta al reiniciar); ya hay 9 eventos entre módulos (`DividendDetectedEvent`, `TransactionRegisteredEvent`, `RatebookPublishedEvent`…). El reset ya funciona (ADR-0055) **sin** evento, a propósito.

### La restricción que manda: un evento nunca lleva un secreto

Todo evento publicado dentro de una transacción con un listener de Modulith se **guarda serializado en `event_publication`** hasta que se entrega, y mañana podría salir a un broker. Si `PasswordResetRequestedEvent` llevara el token, o `UserRegisteredEvent` el código de 6 dígitos, el secreto quedaría en claro en la base de datos, en respaldos y en el broker. ADR-0055 D4 ya lo prohibió.

Por eso el contrato separa dos cosas que el texto de la petición mezcla:

- **El hecho** ("se pidió un reset", "se registró un usuario"): es un evento, durable, sin secretos, útil para auditoría, analítica y avisos.
- **La entrega del secreto** (el enlace o el código): ocurre en el módulo dueño del secreto, por la ruta segura de ADR-0056 D1 (`SecureEmailSender` → en F0, `SecureNotificationSender`), nunca por un evento.

## Decision

### D1. Sobre común de todo evento

Cada evento es un `record` inmutable en la named interface pública de su módulo (`<modulo>.api.events`), versionado y con estos campos de sobre:

```java
public record PasswordChangedEvent(
    UUID eventId,          // único; llave de idempotencia del consumidor
    int schemaVersion,     // 1; un cambio incompatible crea V2, nunca edita V1
    Instant occurredAt,    // instante del hecho (UTC), no el de entrega
    UUID userId,           // sujeto; nunca correo ni teléfono
    String locale,         // "es" | "en", para la plantilla
    /* …campos del evento… */) implements DomainEvent {}
```

```java
// shared/event
public interface DomainEvent {
  UUID eventId();
  int schemaVersion();
  Instant occurredAt();
}
```

Reglas del contrato:

| Regla | Por qué |
|---|---|
| **R1. Sin secretos**: ni tokens, ni códigos, ni hashes de token, ni contraseñas | Se persisten en `event_publication` y pueden salir a un broker |
| **R2. Sin PII directa**: `userId`, no correo ni teléfono; IP solo enmascarada | El consumidor resuelve el contacto con sus propios datos (ADR-0056 D2); el broker no debe ser una copia de los datos personales |
| **R3. Se publica dentro de la transacción del hecho** y se escucha con `@ApplicationModuleListener` | Existe si y solo si el hecho se confirmó; sobrevive a reinicios |
| **R4. Idempotencia por `eventId`** en cada consumidor | El outbox entrega al menos una vez |
| **R5. Solo se agrega**: campos nuevos opcionales; quitar o cambiar significado = `schemaVersion` nuevo y ambos conviven | El consumidor externo se actualiza a su ritmo |
| **R6. Nombre en pasado y del dominio** (`PasswordChanged`, no `SendPasswordEmail`) | Es un hecho, no una orden; el emisor no sabe quién escucha |
| **R7. Llave de ruteo** declarada desde hoy: `user.security::#{userId}` y `portfolio.alerts::#{userId}` | Orden por usuario al pasar a Kafka/RabbitMQ con `@Externalized` (ADR-0047 R10) sin tocar al emisor |
| **R8. `toString` sin datos sensibles** y prueba en `SensitiveRequestToStringRedactionUnitTest` | Mismo criterio que los DTO |

### D2. Catálogo v1

#### 1. `UserRegisteredEvent` — módulo `user`

| Campo | Tipo | Nota |
|---|---|---|
| sobre | — | D1 |
| `registrationMethod` | `LOCAL` \| `GOOGLE` | Google ya llega con correo verificado |
| `emailVerificationRequired` | boolean | `false` para Google |

- **No lleva el código.** El flujo:
  1. `UserService.register` guarda al usuario y publica el evento (misma transacción).
  2. Si `LOCAL`, el listener `UserSecurityEventsListener` (`@ApplicationModuleListener`, tras commit y con reintento del outbox) llama a `EmailVerificationService`, que (módulo `user`) genera el código de 6 dígitos con `SecureRandom`, guarda **su HMAC** en Redis (`auth:emailverify:{userId}`, TTL 15 min, máximo 5 intentos, uno vigente) y lo envía por la ruta segura con la plantilla `email-verification`.
  3. `notification` (ADR-0056) usa el evento para crear su *contact point* y, si quiere, un correo de bienvenida **sin** código.
- Canje: `POST /api/v1/me/email/verify {code}` → 204 (autenticado, error único `EMAIL_VERIFICATION_CODE_INVALID`) y `POST /api/v1/me/email/verify/resend {locale?}` → 202 (límite 3/h por cuenta). Migración `V2026_12_16_02` añade `users.email_verified` (cuentas Google existentes = verificadas) y los tipos de auditoría `PASSWORD_CHANGED`, `EMAIL_VERIFIED`, `EMAIL_VERIFICATION_FAILED`. Se retira `POST /api/v1/users/email/verify`. Reemplaza el stub `UserService.verifyEmail`. Comparación en tiempo constante; al quinto fallo se invalida el código.
- 6 dígitos son 10⁶ combinaciones: lo seguro lo dan el TTL corto, el tope de intentos y que el canje requiere sesión. Para operaciones de dinero no se reutiliza este código.

#### 1b. `EmailVerifiedEvent` — módulo `user` (rev. 2026-12-16, flujo de 2 correos)

Sobre D1 + nada más (`userId`, `locale` del `Accept-Language` de la verificación). Se publica en la misma transacción que marca `email_verified`, solo la primera vez (verificar de nuevo no lo repite). El listener envía la **bienvenida definitiva** ("Tu cuenta está lista" / "Your account is ready") con botón a `{frontend}/{locale}/dashboard`. El outbox entrega al menos una vez: una marca Redis `notify:welcome:{userId}` (`SETNX`, 30 días) evita una segunda bienvenida y se libera si el envío falla, para que el reintento sí envíe. Sin secretos: el correo no lleva enlaces con token.

#### 1c. Enlace de verificación (botón del correo) — rev. 2026-12-17

No es un evento: el correo de verificación lleva, además del código, un botón a `{frontend}/{locale}/verify-email?token=…`. El token (32 bytes Base64 URL) se emite junto con el código y vale lo mismo; se guarda solo su HMAC (`auth:emailverify:link:{hmac}` → userId, y campo `l` en el hash del código). Usar el código o el enlace borra ambos; reenviar reemplaza ambos; TTL 15 min.

- `POST /api/v1/auth/email/verify-link {token}` público (se abre en otro dispositivo, sin sesión). 204 / 400 `EMAIL_VERIFICATION_LINK_INVALID` (un solo error: inexistente, vencido o usado) / 429 `EMAIL_VERIFY_RATE_LIMIT_EXCEEDED`.
- **Solo verifica, nunca emite sesión**: quien tenga acceso al buzón no entra a la cuenta.
- POST, no GET, y la página del frontend verifica solo al hacer clic: los antivirus de correo abren los enlaces.
- Límite por token (5/15 min) + tope global (300/min), no por IP: detrás del BFF todo llega con la IP de Vercel (ADR-0038).
- Canje atómico con `GETDEL`; el token debe coincidir con el vigente del usuario (uno reemplazado no sirve).

#### 2. `PasswordResetRequestedEvent` — módulo `user`

| Campo | Tipo | Nota |
|---|---|---|
| sobre | — | D1 (`userId` solo si la cuenta existe) |
| `outcome` | `LINK_SENT` \| `LIMIT_REACHED` | — |
| `clientIpMasked` | String | `189.203.*.*` |

- Se publica **dentro de la tarea asíncrona** del reset (ADR-0055 rev. 2026-12-16), solo cuando la cuenta existe; así no reabre el canal lateral de tiempo.
- **No lleva el token ni el enlace.** El enlace `{APP_FRONTEND_BASE_URL}/{locale}/reset-password?token=…` (en local `http://localhost:3000/es/reset-password?token=…`) se sigue enviando como hoy, por `SecureEmailSender`.
- Uso: auditoría de negocio, métricas de abuso, y un futuro aviso "alguien pidió restablecer tu contraseña; si no fuiste tú, ignóralo". El correo del enlace ya dice eso, así que v1 no agrega un segundo correo.

#### 3. `PasswordChangedEvent` — módulo `user`

| Campo | Tipo | Nota |
|---|---|---|
| sobre | — | D1 |
| `changeMethod` | `RESET_LINK` \| `PROFILE` | — |
| `sessionsRevoked` | int | Sesiones cerradas |
| `clientIpMasked`, `userAgentSummary` | String | "Chrome en Windows", no el UA completo |

- Lo publican `PasswordRecoveryService.resetPassword` y `UserService.changePassword`.
- Aviso **SECURITY** (obligatorio, solo correo): "Tu contraseña se cambió el 16 dic 2026 a las 10:42 (hora de Ciudad de México) desde Chrome en Windows, IP 189.203.\*.\*. Cuenta \*\*\*\*-\*\*\*\*-7f3a. Si no fuiste tú, recupera tu cuenta." Fecha y hora en la zona del usuario; el ID enmascarado son los últimos 4 hex del `userId`.
- Sin enlace con token en este correo: el botón lleva a `/{locale}/forgot-password`.

#### 4. `NewLoginDetectedEvent` — módulo `user`

| Campo | Tipo | Nota |
|---|---|---|
| sobre | — | D1 |
| `sessionId` | UUID | Para "cerrar esta sesión" desde `/api/v1/me/sessions` |
| `deviceFingerprintHash` | String | HMAC de UA normalizado + familia de IP |
| `userAgentSummary`, `clientIpMasked` | String | — |
| `approximateLocation` | String? | `null` hasta tener geo-IP |
| `loginMethod` | `PASSWORD` \| `GOOGLE` | — |

- **Depende de ADR-0038.** Hoy login y refresh pasan por el BFF de Vercel y registran la IP y el UA de Vercel (en local `127.0.0.1` y UA vacío): con eso **todo** login parecería el mismo dispositivo, o todos nuevos. Hasta que el BFF reenvíe el contexto firmado (ADR-0038), el evento se publica pero el aviso queda **apagado** (`notification.new-login.enabled=false`). Sin parches temporales.
- "Nuevo" = `deviceFingerprintHash` sin login exitoso en los últimos 90 días (tabla `known_device` en `user`). No se avisa en el primer login de una cuenta.

#### 5a. `SplitAdjustedEvent` — módulo `marketdata`, por símbolo

Hoy un split **no se aplica por usuario**: es un ajuste no-mutante por fecha que `portfolio` calcula al leer (ADR-0011, `SplitFactors`), y `marketdata` lo registra o reconduce (`SplitReconductionService`). No existe un paso "split aplicado a la posición de X" que pueda emitir un evento por usuario. Por eso el evento es un hecho de mercado:

| Campo | Tipo | Nota |
|---|---|---|
| sobre | — | D1, sin `userId` ni `locale` (evento por símbolo) |
| `corporateActionId` | UUID | Idempotencia natural |
| `symbol`, `exchangeMic` | String | — |
| `ratioFrom`, `ratioTo` | int | `1-for-100` = from 100, to 1 |
| `effectiveDate` | LocalDate | — |

- Se publica cuando `marketdata` registra el split por primera vez (no en cada reconducción).
- `notification` lo reparte a los tenedores con `notification_subscription` (ADR-0056 D2).
- v1: "AAPL: agrupamiento 1 por 100 efectivo el 16 dic. Tu posición ya refleja el ajuste." v2 agrega "tenías 300, ahora 3" con un puerto de consulta de `portfolio` (`PositionQuantityQuery`), sin que `notification` calcule nada.
- Montos solo en correo y bandeja, no en WhatsApp/SMS (ADR-0056 D9).

#### 5b. `PriceAlertTriggeredEvent` — módulo `watchlist` (nuevo; ADR propio pendiente)

| Campo | Tipo | Nota |
|---|---|---|
| sobre | — | D1 |
| `alertId` | UUID | — |
| `symbol`, `exchangeMic` | String | — |
| `condition` | `ABOVE` \| `BELOW` \| `PCT_CHANGE_DAY` | — |
| `threshold`, `observedPrice` | BigDecimal | — |
| `currency` | String | — |
| `observedAt` | Instant | — |

- Se dispara con histéresis y enfriamiento (ADR-0056 D6). El evaluador vive en `watchlist`, no en `portfolio`.

### D3. Qué se conecta hoy y qué no

| Evento | Emisor listo hoy | Consumidor hoy | Bloqueo |
|---|---|---|---|
| `PasswordResetRequestedEvent` | Sí (tarea del reset) | Auditoría | — |
| `PasswordChangedEvent` | Sí | Correo SECURITY por la ruta segura de `user` mientras no exista `notification` | — |
| `UserRegisteredEvent` + código | Sí | `EmailVerificationService` | Plantilla `email-verification` |
| `EmailVerifiedEvent` | Sí | `SecurityNotificationService` | Bienvenida definitiva |
| `SplitAdjustedEvent` | Sí (registro del split en `marketdata`) | Bandeja/correo cuando exista `notification` (ADR-0056 F3, reparto por símbolo) | F3 |
| `NewLoginDetectedEvent` | Se publica | Aviso apagado | ADR-0038 |
| `PriceAlertTriggeredEvent` | No | — | ADR de watchlist |

Mientras `notification` no exista, los avisos 1 y 3 los envía el propio `user` con `SecureEmailSender`, que es correo de cuenta y es suyo. Los de portafolio esperan a `notification`; **no** se cablea Resend dentro de `marketdata` para luego moverlo.

### D4. Correo bilingüe

Plantillas `{template}/{email}.{es|en}.{html,txt}` con escape por omisión; idioma del evento (`locale`), con `es` por omisión; fechas en la zona horaria del usuario (`America/Mexico_City` por omisión). Remitente con `onboarding@resend.dev` solo entrega al dueño de la cuenta Resend hasta verificar un dominio propio.

## Options Considered

### Opción A: eventos con el secreto adentro (lo que sugiere la petición)
**Pros:** un solo mecanismo. **Cons:** el token y el código quedan en claro en `event_publication`, respaldos y broker; viola ADR-0055 D4. **Descartada.**

### Opción B: eventos sin secretos + ruta segura para entregar secretos (**elegida**)
**Pros:** cumple R1–R2; el outbox da durabilidad a todo lo demás; listo para `@Externalized`. **Cons:** dos mecanismos que explicar; la entrega del secreto no tiene reintento durable (se puede volver a pedir).

### Opción C: eventos efímeros (`@EventListener` sin outbox) para todo
**Pros:** el secreto no se persiste. **Cons:** se pierden avisos de portafolio en un reinicio; no sale a un broker. Útil solo para la ruta segura, que ya es un puerto.

## Consequences

- Cualquier módulo puede emitir un hecho sin saber quién avisa; `notification` se suma después sin tocar emisores.
- Todo evento nuevo pasa por revisión de R1/R2 y prueba de redacción.
- Requiere: `shared.event.DomainEvent`, una migración para `known_device` (cuando ADR-0038 avance) y otra para el estado de verificación de correo (`users` hoy no tiene `email_verified`; nunca editar una migración ya creada).

## Action Items

1. [x] `DomainEvent` en `shared/event` y paquete `user.api.events` (se vuelve named interface cuando otro módulo lo consuma); `marketdata.api.events` pendiente.
2. [x] `PasswordChangedEvent` + correo SECURITY (reset y perfil).
3. [x] `UserRegisteredEvent` + `EmailVerificationService` (código HMAC en Redis, 15 min, 5 intentos) + endpoints verify/resend; retirar stub.
4. [x] `PasswordResetRequestedEvent` desde la tarea asíncrona del reset.
3c. [x] Enlace de verificación de un solo uso en el correo + `POST /api/v1/auth/email/verify-link` (rev. 2026-12-17).
3b. [x] `EmailVerifiedEvent` + correo de bienvenida al verificar (rev. 2026-12-16).
5. [ ] `SplitAdjustedEvent` desde el registro del split en `marketdata`; consumidor en ADR-0056 F3.
6. [ ] `NewLoginDetectedEvent` publicado con aviso apagado; encender tras ADR-0038.
7. [ ] Pruebas: contrato por evento (campos, `schemaVersion`, sin secretos por reflexión), redacción de `toString`, Modulith `Scenario` para publicación tras commit.
