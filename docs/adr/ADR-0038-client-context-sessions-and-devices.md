# ADR-0038: Contexto del cliente por petición: IP, dispositivo y sesiones múltiples

**Status:** Proposed
**Date:** 2026-11-19
**Deciders:** Aristeo (owner)
**Módulos:** `shared` (contexto del cliente y logs), `user` (sesiones y auditoría), `transaction` (auditoría de operaciones); BFF del frontend.
**Relacionado:** [[ADR-0037]] (su sección 1, "IP confiable", queda absorbida aquí), reglas de sesiones del CLAUDE.md (Redis fuente de verdad del refresh token; IP y User-Agent obligatorios; `session_id` en el access token; auditoría en éxito y fracaso).

## Context

**Lo que se ve en Redis (captura del 19.11.2026, entorno local):** `auth:rt:{hash}` con `ipAddress = 127.0.0.1`, `userAgent = ""`, `sessionId`, `userId` y `revoked = true`. En la base de datos, la tabla `sessions` no tiene esos datos.

**Qué guarda hoy cada lugar (verificado en código):**

| Lugar | IP | User-Agent | Dura |
|---|---|---|---|
| Redis `auth:rt:{hash}` | Sí | Sí | Lo que vive el refresh token; se rota en cada refresh |
| Tabla `sessions` | **No** | **No** | Permanente: solo `session_id`, `user`, `login_time`, `logout_time` e `is_active` |
| Tabla `audit_logs` | Sí | Sí | Permanente, pero no guarda el `session_id` |
| Logs (MDC) | Sí (`RequestCorrelationFilter`) | No | Lo que retenga Render |

`GET /api/v1/me/sessions` arma la lista con lo que hay en Redis. Cuando un refresh token vence, la IP y el dispositivo de esa sesión se pierden para siempre.

**Por qué Redis dice `127.0.0.1` y `userAgent` vacío.** El login con contraseña y el refresh **no** los hace el navegador, sino el BFF de Next.js, servidor a servidor (`app/api/auth/login/route.ts` y `refresh/route.ts`), y solo manda `Content-Type`. El backend registra la IP y el User-Agent **del BFF**:

- **Local:** `127.0.0.1` y User-Agent vacío.
- **Producción:** la IP de salida de Vercel, la misma para todos los usuarios.

Consecuencias en producción:

1. **No hay forma de distinguir el escritorio del teléfono:** todas las sesiones con contraseña muestran la misma IP de Vercel y ningún dispositivo.
2. **El límite de login (`LoginRateLimiter`, por IP) mete a todos los usuarios en la misma cuota.** Un atacante puede agotarla y bloquear el login de todos, y la cuota que protege una cuenta se reparte entre todo el tráfico. Es el mismo problema del párrafo sobre la IP del centro de datos: aquí el "centro de datos" es Vercel, visto desde nuestro propio backend.
3. **La auditoría de login y refresh guarda la IP de Vercel.** No permitiría responder "esto se hizo desde la IP 189.200.X.X con un iPhone".

El login con Google sí llega directo del navegador (redirección), así que esas sesiones tienen la IP real.

**Hay tres copias de la lógica de extracción de IP:** `HttpRequestClientKeyResolver` (11 limitadores), `AuditLogService.extractClientIp` y `RequestCorrelationFilter.resolveClientIp`. Las tres toman la **primera** IP de `X-Forwarded-For`, que es la que escribe el cliente (ver ADR-0037). El CLAUDE.md pide una sola implementación.

**Auditoría de operaciones.** `TransactionAuditAdapter` ya registra `TRANSACTION_CREATE/UPDATE/DELETE` con IP y User-Agent de la petición actual. Pero no guarda el `session_id`, así que no se puede saber **desde qué sesión** (qué dispositivo) se hizo una venta.

## Decision

### 1. `ClientContext`: se captura una vez por petición, en un filtro

`ClientContextFilter` (en `shared`) corre justo después de `RequestCorrelationFilter`. Construye un `ClientContext` inmutable y lo deja disponible para el resto de la petición: como atributo de la petición, a través de `ClientContextHolder` y en el MDC.

```java
public record ClientContext(
    String ip,            // resuelta por ClientIpResolver (regla 2)
    String userAgent,     // "" si no viene, nunca null (regla 2 del CLAUDE.md)
    DeviceInfo device,    // familia de navegador, SO y tipo (desktop/mobile/tablet), derivado del UA
    ClientOrigin origin,  // BROWSER_DIRECT | BFF_FORWARDED | UNTRUSTED
    UUID sessionId,       // claim session_id del access token, si la petición está autenticada
    UUID userId) {}
```

- **Nadie vuelve a leer `X-Forwarded-For` ni `User-Agent` a mano.** `AuditLogService`, `AuthService`/`TokenService` (al guardar en Redis y en `sessions`), los limitadores y `RequestCorrelationFilter` leen el `ClientContext`.
- `JwtRequestFilter` completa `sessionId` y `userId` cuando valida el token.
- Se suma al MDC: `client.ip` (enmascarada, ver regla 5), `client.device` (por ejemplo `Chrome/Windows/desktop`), `user.id` y `session.id`. Se limpian en `finally`.

### 2. IP real a través del BFF, de forma que no se pueda falsificar

**BFF (frontend):** en `login`, `refresh` y cualquier llamada servidor a servidor que actúe en nombre de un usuario, reenvía:

- `X-Client-IP`: la IP que Vercel ve del navegador.
- `X-Client-User-Agent`: el `User-Agent` del navegador.
- `X-BFF-Signature`: `HMAC-SHA256(secreto compartido, ip + "\n" + userAgent + "\n" + timestamp)`.
- `X-BFF-Timestamp`.

**Backend (`ClientIpResolver`):**

| Petición | IP y User-Agent que se usan | `origin` |
|---|---|---|
| Trae `X-BFF-Signature` válida y un timestamp de menos de 60 s | `X-Client-IP` y `X-Client-User-Agent` | `BFF_FORWARDED` |
| Trae cabeceras de BFF con firma inválida o vencida | Las de la conexión (se ignoran las reenviadas) + WARN y métrica | `UNTRUSTED` |
| Sin cabeceras de BFF (navegador directo) | La IP según la estrategia del ADR-0037 (`rightmost-xff`/`header`, tras verificar Render) y su User-Agent | `BROWSER_DIRECT` |

- El secreto (`BFF_CLIENT_CONTEXT_SECRET`) vive en las variables de Render y de Vercel y se lee con `@Value`. Nunca se escribe en código ni en logs.
- Sin la firma, cualquiera que llame directo al backend podría mandar `X-Client-IP: lo-que-quiera`. Por eso solo se acepta firmado.

### 3. La tabla `sessions` se vuelve el registro de dispositivos

Migración Flyway que agrega a `sessions`:

| Columna | Se escribe | Para qué |
|---|---|---|
| `login_ip` | Al crear la sesión | IP con la que inició |
| `login_user_agent` | Al crear la sesión | UA completo, truncado a 512 |
| `device_type`, `browser`, `os` | Al crear la sesión | "Chrome en Windows", "Safari en iPhone" |
| `login_origin` | Al crear la sesión | `BROWSER_DIRECT` o `BFF_FORWARDED` |
| `last_seen_at`, `last_ip` | En cada **refresh** (no en cada petición) | "Activo hace 5 min desde otra IP" |
| `revoked_at`, `revoked_reason` | Al revocar | `LOGOUT`, `USER_REVOKED`, `PASSWORD_CHANGED`, `SUSPECTED_FRAUD` |

- **Redis sigue siendo la fuente de verdad del refresh token** (regla 1 del CLAUDE.md), así que **no** se guarda `session_token_hash` en la base. La base guarda el `session_id`, y Redis lo enlaza con su hash (`auth:rt:user:{userId}`). Revocar una sesión hace las dos cosas: `is_active = false` en la base y `revoked = true` en Redis. El access token deja de servir de inmediato, porque `JwtRequestFilter` ya valida en la base que la sesión del claim `session_id` siga activa (regla 4).
- El orden de la regla 3 se respeta: primero se guarda la sesión en la base (ahora con sus datos de dispositivo) y después el refresh token en Redis con ese `sessionId`.
- `GET /api/v1/me/sessions` arma la lista desde la base (sesiones activas) en lugar de Redis, con los campos nuevos: `deviceLabel`, `browser`, `os`, `loginIp` enmascarada, `lastSeenAt` y `current`. Ya no depende de que el refresh token siga vivo.

### 4. Auditoría que responde "quién, cuándo, desde dónde y con qué"

- `audit_logs` suma la columna `session_id` (y `origin`). `AuditLogService.log(...)` la toma del `ClientContext`; las firmas actuales no cambian.
- `TransactionAuditAdapter` escribe una descripción estructurada: tipo, cantidad, símbolo y precio (`SELL 2 BTC @ 62,733.65 USD`). Ejemplo de la respuesta que se podría dar:

  > "El 18-nov a las 23:45 se registró `TRANSACTION_CREATE_SUCCESS` (`SELL 2 BTC`), desde la sesión `c22e3d05…` iniciada en un iPhone (Safari/iOS) desde la IP 189.200.x.x."

- Nota sobre el ejemplo del usuario: esta aplicación **registra** operaciones, no las ejecuta en un exchange. La auditoría demuestra quién **registró** una venta en el portafolio.

### 5. Privacidad: IP y User-Agent son datos personales (LFPDPPP)

- **Logs:** IP enmascarada (IPv4 `/24`: `189.200.141.x`; IPv6 `/48`) y solo la familia del dispositivo, no el User-Agent completo. Alcanza para "¿el error solo pasa en Android?" sin llenar los logs de datos personales.
- **Base de datos** (`sessions`, `audit_logs`): IP completa, porque es la evidencia ante un reclamo. Retención propuesta: 12 meses para `audit_logs` y 90 días para sesiones cerradas (un job de limpieza; la cifra exacta la decide el owner).
- Los tests `AuthNoSecretsInLogsUnitTest` y `SensitiveRequestToStringRedactionUnitTest` se amplían para cubrir la firma del BFF.

### 6. Detección de anomalías (fase 2, fuera de la primera entrega)

Al crear una sesión se compara contra las sesiones de los últimos 90 días del usuario:

| Señal | Cómo se obtiene |
|---|---|
| Dispositivo nuevo (familia SO + navegador nunca visto) | Columnas `os` y `browser` de `sessions` |
| País nuevo | GeoLite2 de MaxMind **local** (archivo `.mmdb`, sin llamada externa por login). Se agrega a `sessions` como `login_country` |
| "Viaje imposible" | País distinto al de una sesión activa en menos de N horas |

Si se cumplen dos señales: evento `AUTH_LOGIN_ANOMALY` en la auditoría y aviso al usuario por correo, con un enlace para revocar la sesión. No se bloquea automáticamente en la primera versión, para no dejar fuera a quien viaja.

## Options Considered

### Opción A: Filtro + `ClientContext` + BFF firmado + `sessions` como registro de dispositivos (elegida)

| Dimensión | Evaluación |
|---|---|
| Complejidad | Media: un filtro, una migración, cambios en el BFF |
| Seguridad | La IP deja de ser falsificable, tanto directo como a través del BFF |
| Valor | Lista de dispositivos durable, auditoría ligada a la sesión y base para la detección de fraude |
| Familiaridad | Filtros y MDC ya existen (`RequestCorrelationFilter`) |

### Opción B: Seguir leyendo IP y User-Agent en cada servicio

**Contras:** ya hay tres copias distintas de la lógica, y ninguna resuelve el BFF. Descartada.

### Opción C: Guardar todo solo en Redis

**Contras:** se pierde al vencer el refresh token: no hay historial para una disputa, ni base para comparar dispositivos. Descartada.

### Opción D: Que el BFF reenvíe la IP sin firma

**Contras:** el backend es público; cualquiera podría mandar `X-Client-IP` falsa y evadir los límites o ensuciar la auditoría. Descartada.

### Opción E: Quitar el BFF del login (que el navegador llame directo)

**Contras:** el BFF existe para guardar el refresh token en una cookie de su dominio (contrato del login con Google, PR #7). Cambiarlo es otro proyecto.

## Trade-off Analysis

- **`last_seen_at` solo en el refresh.** Actualizarlo en cada petición daría precisión al minuto a cambio de una escritura por petición. En el refresh (cada ~15 min, según la vida del access token) alcanza para "activo hace 15 min".
- **Parsear el User-Agent.** Una librería pequeña (por ejemplo `ua-parser` / `uap-java`) da familia de navegador, SO y tipo. Los UA mienten y los navegadores los están recortando (Client Hints), así que el dispositivo es una ayuda, no una prueba. Para eso está la IP.
- **IP enmascarada en logs, completa en base.** Los logs se copian a más lugares (Render, herramientas de soporte); la base tiene control de acceso. La prueba fuerte vive en la base.
- **El HMAC del BFF agrega un secreto compartido que rotar.** Es preferible a confiar en cabeceras sin firmar. La ventana de 60 s acota la repetición de una firma capturada.

## Consequences

- **Más fácil:**
  - Ver "Chrome en Windows" y "Safari en iPhone" como sesiones distintas y revocar una sola.
  - Responder un reclamo con fecha, sesión, dispositivo e IP.
  - El límite de login vuelve a ser por usuario real y no por Vercel.
  - Filtrar errores por familia de dispositivo en los logs.
- **Más difícil:** un cambio coordinado entre backend y frontend (el BFF debe firmar antes de que el backend confíe), un secreto más en Render y Vercel, y una migración.
- **Por revisar después:**
  - Detección de anomalías (fase 2).
  - Retención exacta.
  - Si el login debe salir del BFF (Opción E).

## Action Items

**Antes de escribir código:**

1. [ ] Verificar en Render qué cabeceras de IP llegan (Action Item 1 del ADR-0037); define la regla para `BROWSER_DIRECT`.
2. [ ] Confirmar con el owner la retención de `sessions` y `audit_logs`.

**Fase 1 (backend):**

3. [ ] `ClientIpResolver` + `ClientContext` + `ClientContextFilter` en `shared`; reemplazan las tres copias (`HttpRequestClientKeyResolver`, `AuditLogService.extractClientIp`, `RequestCorrelationFilter.resolveClientIp`). Tests: XFF falso ignorado, firma del BFF válida, inválida y vencida, UA ausente → `""`.
4. [ ] Migración de `sessions` (columnas de la regla 3) y de `audit_logs` (`session_id`, `origin`); `AuthService`/`TokenService` escriben los datos del dispositivo al crear la sesión y `last_seen_*` al refrescar.
5. [ ] `GET /api/v1/me/sessions` desde la base, con los campos nuevos; `DELETE` llena `revoked_at` y `revoked_reason`.
6. [ ] MDC con IP enmascarada y dispositivo; patrón de Logback local con `client.device`.
7. [ ] Descripción estructurada en `TransactionAuditAdapter`.

**Fase 1 (frontend, coordinado):**

8. [ ] El BFF firma y reenvía `X-Client-IP`, `X-Client-User-Agent`, `X-BFF-Timestamp` y `X-BFF-Signature` en login y refresh; `BFF_CLIENT_CONTEXT_SECRET` en Vercel y en Render.
9. [ ] La pantalla de sesiones muestra dispositivo, IP enmascarada y "activo hace…".

**Fase 2:**

10. [ ] GeoLite2 local + `login_country` + `AUTH_LOGIN_ANOMALY` + correo de aviso.
