# ADR-0056: Módulo de notificaciones multicanal (correo, WhatsApp, SMS y bandeja en la app)

**Status:** Proposed
**Date:** 2026-12-13
**Deciders:** Aristeo Ortiz (dueño de producto y arquitectura)
**Módulos afectados:** nuevo `notification`; productores `user`, `transaction`, `marketdata`, `portfolio`; futuros `watchlist` y SEC filings
**Relacionados:** ADR-0055 (recuperación de contraseña, Resend), ADR-0039 (outbox de Modulith), ADR-0047 D0/R10 (fronteras de módulo, `@Externalized`), ADR-0024 / ADR-0014 (eventos de dividendos y corporate actions), ADR-0037 / ADR-0038 (IP y contexto de cliente), Statement import (Postgres como cola, `DEAD_LETTER`)

## Context

Hoy hay **un solo envío**: el correo de recuperación de contraseña (ADR-0055), con un puerto y un adaptador de Resend que viven dentro de `user`. La verificación de correo es un stub (`UserService.verifyEmail` no valida nada). Se quieren seis tipos de aviso por tres canales:

| Aviso | Origen del hecho | ¿Lleva un secreto? | Audiencia |
|---|---|---|---|
| Reset de contraseña | `user` | Sí (token de un uso) | 1 usuario, conocido |
| Verificación de correo | `user` | Sí (token) | 1 usuario, conocido |
| Dividendos (anunciado / acreditado) | `marketdata` (por símbolo) → `transaction` (por usuario) | No | Tenedores del símbolo |
| Watchlist (precio cruza un umbral, % del día) | `watchlist` (no existe) | No | Quien sigue el símbolo |
| Corporate actions (split, fusión, spin-off…) | `marketdata` / admin (ADR-0014/0015) | No | Tenedores |
| SEC filings (8-K, 10-Q, 10-K, Form 4…) | proveedor nuevo (EDGAR, no existe) | No | Tenedores + watchlist |

Canales: **correo, WhatsApp y SMS**. Se agrega un cuarto canal que cuesta casi nada y es el que más se usa en apps financieras: **bandeja en la app** (campana).

### Fuerzas

- **Monolito modular** con Spring Modulith y outbox JDBC ya activo (`event_publication`, `republish-outstanding-events-on-restart=true`). Una instancia en Render; debe aguantar varias sin cambiar el diseño.
- **Regla de ADR-0055:** un mensaje con secreto **no** puede pasar por `event_publication`, porque el outbox persistiría el token en claro.
- **Fronteras (CLAUDE.md, ADR-0047 D0):** ningún módulo importa clases internas de otro; solo puertos y eventos. `user → notification` y `notification → user` a la vez sería un ciclo.
- **Costo por mensaje:** correo ≈ 0; WhatsApp y SMS cuestan por mensaje y el SMS es blanco de *SMS pumping* (fraude por tráfico a números premium).
- **Ráfagas:** un 8-K de AAPL o un dividendo de un símbolo popular puede producir miles de avisos en el mismo segundo.
- **Cumplimiento:** LFPDPPP (México) para datos personales y teléfono; política de opt-in de WhatsApp Business (plantillas aprobadas para mensajes iniciados por la empresa); CAN-SPAM y `List-Unsubscribe` de un clic (RFC 8058) para avisos no transaccionales; SPF/DKIM/DMARC.

## Requirements

**Funcionales**
- RF1. Un aviso se define una vez (categoría + plantilla por canal e idioma) y cualquier módulo lo dispara sin conocer al proveedor.
- RF2. El usuario elige, por categoría, qué canales quiere, horario de silencio en su zona horaria y modo resumen diario.
- RF3. La categoría **SECURITY** (reset, verificación, más adelante "nuevo inicio de sesión") no se puede apagar y solo sale por correo.
- RF4. WhatsApp y SMS exigen teléfono verificado (OTP) y opt-in explícito por canal; `STOP` lo revoca.
- RF5. Bandeja en la app: listar, marcar leído, contador de no leídos.
- RF6. Un rebote duro o una queja de spam suprime ese destino para todo aviso que no sea SECURITY.

**No funcionales**
- RNF1. Cero envíos dentro de la transacción del negocio; la petición HTTP nunca espera al proveedor.
- RNF2. Entrega **al menos una vez** con idempotencia: el mismo hecho no produce dos avisos al mismo usuario por el mismo canal.
- RNF3. Una caída de Resend o Twilio no pierde avisos (reintentos con espera creciente y `DEAD_LETTER`).
- RNF4. 10 000 avisos de una ráfaga se encolan en segundos y se envían respetando el límite de cada proveedor.
- RNF5. Ningún token, enlace con token, teléfono completo ni cuerpo de mensaje en logs (mismas pruebas que `AuthNoSecretsInLogsUnitTest`).
- RNF6. El módulo se puede extraer a un servicio aparte sin tocar a los productores.

## Decision

Crear el módulo de aplicación **`notification`** dentro del monolito. Recibe hechos por **dos entradas** según lleven secreto o no, los convierte en avisos por usuario, decide canales con las preferencias, los encola en **Postgres como cola** y los entrega con **adaptadores por canal** detrás de puertos.

```mermaid
flowchart LR
  subgraph Productores
    U[user]:::m
    T[transaction]:::m
    MD[marketdata]:::m
    W[watchlist]:::m
    SEC[sec-filings]:::m
    P[portfolio]:::m
  end

  U -- "SecureNotificationSender (puerto síncrono, sin outbox)" --> SEC_IN
  T -- "eventos por usuario (outbox)" --> EV_IN
  MD -- "eventos por símbolo (outbox)" --> EV_IN
  W -- "eventos por usuario / símbolo" --> EV_IN
  SEC -- "SecFilingDetectedEvent" --> EV_IN
  P -- "PositionOpened/Closed" --> SUBS

  subgraph notification
    SEC_IN[Ruta segura<br/>executor propio, en memoria]
    EV_IN[Listener @ApplicationModuleListener]
    SUBS[(notification_subscription<br/>symbol → users)]
    FAN[Fan-out por suscripción]
    PREF[Preferencias + supresión<br/>+ horario + topes]
    Q[(notification_delivery<br/>cola SKIP LOCKED)]
    INBOX[(notification<br/>bandeja)]
    DISP[Dispatcher + reintentos]
    EV_IN --> FAN --> PREF
    SUBS --> FAN
    PREF --> INBOX
    PREF --> Q --> DISP
  end

  SEC_IN --> EMAIL
  DISP --> EMAIL[EmailChannel<br/>Resend]
  DISP --> WA[WhatsAppChannel<br/>Twilio / Meta Cloud]
  DISP --> SMS[SmsChannel<br/>Twilio]
  EMAIL -. webhooks firmados .-> WH[Webhook inbound<br/>estado, rebote, STOP]
  WA -.-> WH
  SMS -.-> WH
  WH --> PREF

  classDef m fill:#eef,stroke:#88a
```

### D1. Dos entradas: segura y por eventos

**Ruta segura (SECURITY):** `notification` expone en su named interface `api` el puerto

```java
public interface SecureNotificationSender {
  void send(SecureNotification n); // recipient email, locale, template, Map<String,String> secrets
}
```

- `user` lo llama **después del commit** (`TransactionSynchronization.afterCommit`), con el correo y el idioma explícitos.
- El envío corre en un executor propio, acotado y fuera de la petición (igual que ADR-0055 D4). Reintenta en memoria 3 veces (1 s, 5 s, 30 s) y luego desiste: el token dura 30 min y el usuario puede pedir otro.
- **Nunca** se persiste el cuerpo. En `notification_delivery` queda solo `template`, `channel`, hash del destinatario, estado y `provider_message_id`, para poder auditar "se envió" sin guardar el enlace.
- Se descarta cifrar el payload en la cola (AES-GCM con TTL) por ahora: añade gestión de llaves para ganar reintentos durables de un mensaje que el usuario puede volver a pedir. Se revisa si la tasa de fallo del proveedor lo justifica.

**Ruta por eventos (resto de categorías):** los productores publican eventos de dominio en su `port.out` / `api`, y `notification` los escucha con `@ApplicationModuleListener` (async + `AFTER_COMMIT` + registrado en el outbox de Modulith). Así el aviso existe **si y solo si** el hecho se confirmó, y sobrevive a un reinicio.

### D2. Sin ciclos: `notification` no depende de nadie para saber a quién avisar

- **Destinatarios propios:** `notification` guarda sus *contact points* (correo, teléfono E.164, idioma, zona horaria). Los llena escuchando `UserRegisteredEvent`, `UserEmailChangedEvent`, `UserDeletedEvent` que `user` publica. Así `notification` nunca llama a `user`, y `user → notification.api` es la única flecha.
- **Audiencia:** dos tipos de evento.
  - *Hecho por usuario* (quien lo publica ya sabe el `userId`): `DividendCreditedEvent`, `CorporateActionAppliedEvent`, `WatchlistThresholdCrossedEvent`.
  - *Hecho por símbolo* (mercado): `DividendDetectedEvent` (ya existe), `CorporateActionAnnouncedEvent`, `SecFilingDetectedEvent`. Se reparten con la tabla **`notification_subscription (topic, user_id, source)`**, donde `topic = "symbol:AAPL"` y `source ∈ {HOLDING, WATCHLIST}`. `portfolio` publica `PositionOpenedEvent` / `PositionClosedEvent` y `watchlist` publica `WatchlistItemAdded/Removed`; `notification` mantiene la tabla. Es pub/sub por tópico dentro del monolito y es el mismo modelo que se usaría con Kafka.
- La regla: **el módulo que conoce al usuario publica por usuario; los hechos de mercado se publican por símbolo y nadie fuera de `notification` reparte.**

### D3. Modelo de datos (esquema propio del módulo, sin FK a `users` — ADR-0047 D0)

| Tabla | Propósito | Claves |
|---|---|---|
| `notification_contact_point` | correo, teléfono E.164 cifrado + `phone_hash` para buscar, `verified_at`, `opt_in_whatsapp_at`, `opt_in_sms_at`, locale, timezone | `user_id` |
| `notification_preference` | `(user_id, category, channel) → enabled`, `digest`, `quiet_hours` | PK compuesta |
| `notification_subscription` | `topic`, `user_id`, `source` | único `(topic, user_id, source)` |
| `notification` | bandeja: `category`, `template`, `params jsonb` (sin secretos), `read_at`, `source_event_id` | único `(source_event_id, user_id, template)` |
| `notification_delivery` | una fila por canal: `status`, `attempts`, `next_attempt_at`, `provider`, `provider_message_id`, `last_error_code` | único `dedupe_key` |
| `notification_suppression` | destino suprimido (hash), motivo `HARD_BOUNCE`/`COMPLAINT`/`STOP`, fecha | `(channel, address_hash)` |
| `notification_webhook_receipt` | id de evento del proveedor ya procesado | único `(provider, event_id)` |

`dedupe_key = category:sourceEventId:userId:channel` garantiza RNF2 aunque el outbox entregue dos veces.

Estados de `notification_delivery`: `PENDING → SENDING → SENT → DELIVERED | FAILED → (reintento) | DEAD_LETTER`; además `SUPPRESSED`, `SKIPPED_PREFERENCE`, `DEFERRED_QUIET_HOURS`, `DIGESTED`.

### D4. Categorías y canales por omisión

| Categoría | Ejemplos | Correo | Bandeja | WhatsApp | SMS | ¿Se puede apagar? |
|---|---|:---:|:---:|:---:|:---:|:---:|
| `SECURITY` | reset, verificación | **siempre** | — | nunca | nunca | No |
| `PORTFOLIO_EVENT` | dividendo acreditado, corporate action aplicada | ✅ | ✅ | opt-in | ✗ | Sí |
| `MARKET_ALERT` | watchlist, dividendo anunciado | — | ✅ | opt-in | opt-in | Sí |
| `FILING` | SEC 8-K/10-Q/10-K/Form 4 | resumen diario | ✅ | opt-in (solo 8-K) | ✗ | Sí |

- **Un enlace con token nunca sale por SMS ni WhatsApp**: el SIM swap y la vista previa en pantalla bloqueada lo exponen.
- SMS solo para alertas que el usuario pidió explícitamente; es el canal más caro y el más abusado.

### D5. Entrega: Postgres como cola

- Mismo patrón ya probado en statement import: un `@Scheduled` cada 2 s toma lotes con `SELECT … WHERE status IN ('PENDING','FAILED') AND next_attempt_at <= now() ORDER BY priority, next_attempt_at LIMIT 100 FOR UPDATE SKIP LOCKED`. Funciona con varias instancias sin coordinador.
- Reintentos con espera exponencial y *jitter* (30 s, 2 min, 10 min, 1 h, 6 h); tras 5 intentos, `DEAD_LETTER` y endpoint admin para reintentar.
- **Clasificación de errores del proveedor** (lección de ADR-0036): 4xx de validación o destino inválido → no se reintenta y suprime si aplica; 401/403 → alarma de credencial, no se reintenta en bucle; 429/5xx/timeout → reintento.
- **Límite por proveedor** con el `RedisRateLimitStore` existente (token bucket compartido entre instancias) y *circuit breaker* por proveedor para no golpear a uno caído.
- **Prioridad**: `PORTFOLIO_EVENT` > `MARKET_ALERT` > `FILING` (SECURITY no pasa por la cola).
- Un fan-out grande (10 000 tenedores) se inserta en lotes de 500 con `INSERT … ON CONFLICT (dedupe_key) DO NOTHING`; el envío se reparte solo por el límite de tasa.

### D6. Preferencias, silencio, resumen y topes

- Horario de silencio en la zona horaria del usuario: lo no urgente pasa a `DEFERRED_QUIET_HOURS` con `next_attempt_at` al fin del silencio.
- Resumen diario: los avisos con `digest=true` se marcan `DIGESTED` y un job arma **un** correo por usuario a su hora local.
- **Anti-spam por diseño**: watchlist con histéresis y enfriamiento (no se repite la misma alerta del mismo símbolo en 4 h salvo que el precio cruce de nuevo tras volver a la banda); tope de 20 WhatsApp/SMS por usuario por día; agrupación ("3 dividendos acreditados hoy").
- **Tope de gasto global** por día para WhatsApp/SMS (`notification.sms.daily-budget`), con alarma y corte.

### D7. Proveedores (adaptadores detrás de `EmailChannel`, `WhatsAppChannel`, `SmsChannel`)

| Canal | Elección | Respaldo / motivo |
|---|---|---|
| Correo | **Resend** (ya integrado en ADR-0055) | El adaptador se mueve de `user` a `notification`. Dos subdominios de envío: `auth.` para SECURITY y `alerts.` para el resto, así una queja en alertas no daña la entrega de los resets. SPF, DKIM y DMARC `p=quarantine` |
| WhatsApp | **Twilio** al inicio | Mismo contrato y firma de webhook que SMS, Verify para el OTP. Puerto listo para pasar a **Meta WhatsApp Cloud API** directo si el volumen hace que la comisión de Twilio pese. Solo plantillas aprobadas (categoría *utility*) para mensajes iniciados por nosotros |
| SMS | **Twilio** | Geo-permisos limitados a MX y US; Verify con su protección contra fraude para el OTP del teléfono |

Cada proveedor nuevo sigue el protocolo del CLAUDE.md: credenciales por `@Value` desde variables de entorno (`RESEND_*`, `TWILIO_ACCOUNT_SID`, `TWILIO_AUTH_TOKEN`, `TWILIO_MESSAGING_SERVICE_SID`, `TWILIO_VERIFY_SID`) y su `*CredentialsIT` en `com.mx.cryptomonitor.integration.marketdata` (o un paquete hermano `integration.notification`, a decidir al aceptar), verificado con `mvn test "-Dtest=*CredentialsIT"`.

### D8. Webhooks de entrada (estado, rebotes, `STOP`)

- `POST /api/v1/webhooks/notification/{provider}` público pero **con firma obligatoria**: Resend (Svix, `svix-signature` + tolerancia de 5 min), Twilio (`X-Twilio-Signature` sobre URL + parámetros), Meta (`X-Hub-Signature-256`). Firma inválida → 401 Problem Detail y métrica.
- Idempotente por `notification_webhook_receipt`. Rebote duro o queja → `notification_suppression`; `STOP`/`BAJA` → revoca el opt-in del canal y responde la confirmación que exige el operador.
- La URL no se publica en el OpenAPI público.

### D9. Plantillas

- Versionadas en `src/main/resources/notification/templates/{template}/{channel}.{locale}.{html|txt}`, motor con escape por omisión (Thymeleaf modo HTML y TEXT). Las variables se validan contra una lista declarada por plantilla; un parámetro de más o de menos falla en prueba, no en producción.
- Las de WhatsApp se registran en Meta con el mismo nombre; el adaptador manda nombre + variables, nunca texto libre.
- Textos de los términos financieros desde el Terminology Service (ADR-0049) para no inventar nombres distintos a los de la pantalla.
- Correo no SECURITY con `List-Unsubscribe` + `List-Unsubscribe-Post: List-Unsubscribe=One-Click` (enlace firmado HMAC, sin sesión).
- Mínimo de datos en canales visibles en pantalla bloqueada: en WhatsApp/SMS "Se acreditó un dividendo de MSFT" sin montos; el monto se ve en la app.

### D10. API para el frontend

| Endpoint | Uso |
|---|---|
| `GET /api/v1/me/notifications?cursor=&unreadOnly=` | bandeja paginada por cursor |
| `GET /api/v1/me/notifications/unread-count` | campana |
| `POST /api/v1/me/notifications/{id}/read`, `POST …/read-all` | marcar leído |
| `GET/PUT /api/v1/me/notification-preferences` | matriz categoría × canal, silencio, resumen |
| `POST /api/v1/me/contact-points/phone` → `POST …/phone/verify` | alta de teléfono con OTP (Twilio Verify) |
| `POST /api/v1/me/contact-points/phone/opt-in {channel}` | consentimiento explícito, se guarda fecha, IP y UA (patrón de CLAUDE.md) |

Todo bajo `ROLE_USER`, filtrado por `userId` del JWT (`findByIdAndUserId`, sin IDOR). Tiempo real (SSE para la campana) queda fuera; el frontend consulta `unread-count`.

### D11. Seguridad y privacidad

- Teléfono cifrado en reposo (AES-GCM, llave por variable de entorno) + `phone_hash` HMAC para buscar y suprimir; en logs solo los últimos 2 dígitos.
- Ni tokens ni cuerpos en logs, `toString` ni en `event_publication`; las pruebas de redacción existentes se extienden a los DTO nuevos.
- Límites: OTP de teléfono 3/hora por usuario y 10/hora por IP; alta de teléfono con números premium y países fuera de la lista bloqueados.
- Auditoría (ADR-0039): `NOTIFICATION_PHONE_VERIFIED`, `NOTIFICATION_OPT_IN_CHANGED`, `NOTIFICATION_PREFERENCES_CHANGED`. El envío en sí no se audita en `audit_logs` (vive en `notification_delivery`).
- Retención: bandeja 180 días, `notification_delivery` 90 días, supresiones indefinidas (como hash). Al borrar la cuenta (`UserDeletedEvent`) se borran contact points, preferencias, suscripciones y bandeja (derechos ARCO).

### D12. Camino a escalar

1. Hoy: todo en proceso, cola en Postgres, una instancia.
2. Varias instancias: ya funciona (SKIP LOCKED + límite en Redis).
3. Consumidores fuera del proceso o volumen alto: anotar los eventos productores con `@Externalized("notification.events::#{userId}")` (ADR-0047 R10) y mover `notification` a su propio servicio que consuma de Kafka/RabbitMQ. Los productores no cambian; `SecureNotificationSender` pasa a ser un cliente HTTP interno con mTLS.

## Options Considered

### Opción A: cada módulo envía lo suyo (lo que hay hoy con ADR-0055)
| Dimensión | Evaluación |
|---|---|
| Complejidad | Baja al principio, alta con 6 avisos × 3 canales |
| Costo | Bajo |
| Escalabilidad | Mala: sin cola, sin reintentos, sin preferencias centrales |
| Familiaridad | Alta |

**Pros:** nada nuevo que aprender. **Cons:** cada módulo duplica Resend/Twilio, preferencias y supresión; nadie puede apagar "todas las alertas de WhatsApp"; sin idempotencia.

### Opción B: módulo `notification` en el monolito, outbox de Modulith + Postgres como cola (**elegida**)
| Dimensión | Evaluación |
|---|---|
| Complejidad | Media (≈7 tablas, 1 worker, 3 adaptadores) |
| Costo | Solo proveedores; sin infraestructura nueva |
| Escalabilidad | Miles de avisos/min con Postgres; extraíble a servicio |
| Familiaridad | Alta: reutiliza outbox, cola de statement import, limitador Redis, Problem Detail |

**Pros:** cero infraestructura nueva, consistencia transaccional con el hecho, sin ciclos, camino claro a Kafka. **Cons:** el worker y los webhooks son código nuestro que hay que mantener; la cola en Postgres tiene techo (~cientos de envíos/s), lejos del volumen actual.

### Opción C: orquestador SaaS (Novu, Knock, Courier)
| Dimensión | Evaluación |
|---|---|
| Complejidad | Baja para bandeja, preferencias y plantillas |
| Costo | Plan por volumen de avisos + proveedores debajo |
| Escalabilidad | Alta |
| Familiaridad | Nueva |

**Pros:** bandeja y editor de plantillas listos. **Cons:** teléfono, correo y tenencias del usuario salen a un tercero más (LFPDPPP, aviso de privacidad); igual hay que construir la ruta segura y el fan-out por símbolo; dependencia de su disponibilidad para un aviso de seguridad. Novu autohospedado agrega MongoDB y Redis propios.

### Opción D: microservicio de notificaciones + Kafka desde el día uno
| Dimensión | Evaluación |
|---|---|
| Complejidad | Alta (broker, despliegue, contratos, observabilidad distribuida) |
| Costo | Broker administrado + otro servicio en Render |
| Escalabilidad | La mayor |
| Familiaridad | Baja |

**Pros:** independencia total. **Cons:** resuelve un volumen que no existe; B llega aquí sin reescribir (D12).

## Trade-off Analysis

- **B vs C:** C ahorra la bandeja y el editor, pero lo difícil de este sistema (secreto fuera del outbox, fan-out por tenencia, sin ciclos entre módulos, supresión y opt-in con trazabilidad) hay que hacerlo igual. Con B los datos personales y financieros se quedan en nuestra base.
- **B vs D:** D da aislamiento de fallas, pero hoy una sola instancia procesa en segundos cualquier ráfaga realista. B conserva la frontera (solo eventos y un puerto) para que extraerlo sea mover código, no rediseñar.
- **Twilio vs Meta directo para WhatsApp:** Twilio cobra comisión por mensaje encima de Meta, pero unifica SMS, WhatsApp y Verify con una firma de webhook y un contrato. Con volumen bajo gana la simplicidad; el puerto permite cambiar.
- **Ruta segura en memoria vs cifrada en cola:** se pierde durabilidad para el reset si el proceso muere justo al enviar; a cambio no se guarda el token en ningún lado. Aceptable porque el usuario puede volver a pedirlo y la respuesta es 202 siempre.

## Consequences

**Más fácil**
- Un aviso nuevo = evento + plantillas + una fila en el catálogo de categorías.
- El usuario controla todo desde una pantalla; un `STOP` o un rebote se respeta en todos los avisos.
- Verificación de correo deja de ser stub reutilizando la ruta segura y el patrón de token de ADR-0055.

**Más difícil**
- Mantener plantillas en 3 canales × 2 idiomas y registrar las de WhatsApp en Meta (aprobación de 1–2 días).
- Operar `DEAD_LETTER`, supresiones y presupuesto de SMS.
- `portfolio` debe publicar `PositionOpened/Closed` de forma fiable o la suscripción por tenencia se desincroniza; hace falta un job de reconciliación nocturno.

**A revisar**
- Cifrar la ruta segura si la tasa de fallo de Resend lo justifica.
- Push nativo / web push cuando exista app móvil o PWA.
- SSE para la campana en tiempo real.
- Watchlist y SEC filings necesitan su propio ADR (modelo, proveedor EDGAR con `User-Agent` de contacto y límite de 10 req/s, `SecEdgarCredentialsIT`); este ADR solo fija el contrato de sus eventos.

## Action Items

**F0 — base (sin canales nuevos)**
1. [ ] Módulo `notification` con named interfaces `api` (puerto seguro) y `events`; pruebas Modulith/ArchUnit en verde.
2. [ ] Migraciones nuevas (nunca editar una ya creada): tablas de D3.
3. [ ] Mover el adaptador de Resend de `user` a `notification`; `user` usa `SecureNotificationSender`. Sin cambio visible para ADR-0055.
   - Punto de partida (2026-12-13, en `feature/password-recovery`, sin commit): ya está separado en `SecureEmailSender` (puerto neutro que recibe `SecureEmail(to, subject, html, text)` ya renderizado), `PasswordResetEmailRenderer` (plantilla es/en en `user`) y `ResendSecureEmailAdapter` (solo hace `POST /emails`). El executor se llama `passwordResetMailExecutor`.
   - Por decidir en F0: mover `PasswordResetEmailRenderer` a `notification` como plantilla, para que `SecureNotificationSender` reciba `{recipient, locale, template, secrets}` como dice D1 y las plantillas vivan en un solo lugar (D9), o quedarse con la forma ya renderizada. Recomendado: moverlo. Renombrar el executor a `secureNotificationExecutor`.
4. [ ] `user` publica `UserRegistered/EmailChanged/Deleted`; `notification` llena contact points.

**F1 — seguridad**
5. [ ] Verificación de correo real (token HMAC en Redis, 24 h, un uso) por la ruta segura; reemplaza el stub de `verifyEmail`.
6. [ ] Webhook de Resend con firma Svix + supresión.

**F2 — bandeja y avisos de portafolio**
7. [ ] Cola `notification_delivery` + dispatcher SKIP LOCKED + reintentos + `DEAD_LETTER` + endpoint admin.
8. [ ] Endpoints de bandeja y preferencias (D10).
9. [ ] `transaction` publica `DividendCreditedEvent`; corporate actions publican `…AppliedEvent`.

**F3 — fan-out por símbolo**
10. [ ] `notification_subscription` alimentada por `portfolio` + reconciliación nocturna.
11. [ ] `DividendDetectedEvent` y `CorporateActionAnnouncedEvent` → bandeja + resumen diario.

**F4 — WhatsApp y SMS**
12. [ ] Twilio: alta de teléfono con Verify, opt-in, plantillas de WhatsApp aprobadas, geo-permisos, presupuesto diario, webhook firmado y `STOP`.
13. [ ] `TwilioCredentialsIT` y `ResendCredentialsIT`; `mvn test "-Dtest=*CredentialsIT"` en verde.

**F5 — dependen de otros ADR**
14. [ ] ADR de watchlist (umbral, histéresis, enfriamiento) → `WatchlistThresholdCrossedEvent`.
15. [ ] ADR de SEC filings (EDGAR) → `SecFilingDetectedEvent`.

**Transversal**
16. [ ] Métricas por canal/proveedor/estado, latencia de entrega y tamaño de cola; alarma con `DEAD_LETTER > 0` y gasto de SMS al 80 %.
17. [ ] Variables nuevas en Render y `application-test.properties` con valores dummy y canales apagados por omisión (`notification.channels.whatsapp.enabled=false`).
