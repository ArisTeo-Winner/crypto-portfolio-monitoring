# ADR-0055: Recuperación de contraseña por correo

**Status:** Accepted (2026-12-13)
**Date:** 2026-12-13
**Deciders:** Aristeo Ortiz (dueño de producto y arquitectura)
**Módulos afectados:** `user` (REST, servicio, tokens en Redis, correo), `shared` (limitador por llave)
**Relacionados:** ADR-0037 (límites por IP y `X-Forwarded-For`), ADR-0038 (contexto de cliente), ADR-0039 (auditoría asíncrona)

## Context

El login no tiene "¿Olvidaste tu contraseña?". Existía `POST /api/v1/users/password/reset {email}`, pero era un stub: respondía 202 sin generar token ni enviar nada. **El backend no tenía ningún mecanismo de envío de correo.**

## Decision

### D1. Contrato

| Endpoint | Cuerpo | Respuesta |
|---|---|---|
| `POST /api/v1/auth/password/forgot` | `{"email", "locale"?: "es"\|"en"}` | **202 siempre**, exista o no el correo |
| `POST /api/v1/auth/password/reset` | `{"token", "newPassword"}` | 204; 400 `PASSWORD_RESET_TOKEN_INVALID`; 400 `VALIDATION_ERROR` |

Ambos públicos; 429 `PASSWORD_RESET_RATE_LIMIT_EXCEEDED` con `Retry-After`. Errores RFC 9457 con `errorCode`. Se retira el stub `/api/v1/users/password/reset`.

### D2. Token

- 32 bytes de `SecureRandom` en base64url; viaja solo en el enlace del correo.
- En Redis se guarda **solo el HMAC-SHA256** (mismo secreto que los refresh tokens): quien lea Redis no puede canjearlo.
- TTL 30 min (`password-reset.token-ttl-minutes`), **un solo uso** (`GETDEL` atómico) y **uno vigente por usuario** (emitir otro invalida el anterior).
- Inválido, vencido y usado comparten un solo código de error, a propósito.

### D3. Al canjear

- Contraseña nueva con BCrypt; mismas reglas que el registro, que se validan **antes** de consumir el token.
- Se revocan todos los refresh tokens y se cierran todas las filas de `sessions`. El usuario vuelve a iniciar sesión.
- Una cuenta creada con Google (sin contraseña) también recibe el enlace y queda con contraseña además de Google.

### D4. Correo con Resend

- `PasswordResetEmailRenderer` (en `user/application`) arma asunto, HTML y texto en es/en; el puerto neutro `SecureEmailSender` recibe solo `{to, subject, html, text}` y el adaptador `ResendSecureEmailAdapter` hace `POST /emails` con `Authorization: Bearer`, sin saber nada del reset. Es la semilla del `SecureNotificationSender` de ADR-0056 F0.
- **Asíncrono** en su propio executor: la respuesta HTTP no espera al proveedor, así el tiempo de respuesta no delata si el correo existe. Un fallo del proveedor se registra (solo el código HTTP) y no afecta la respuesta.
- No se usa un evento de aplicación para el envío: el outbox de Modulith (ADR-0039) persistiría el token en `event_publication`.
- El enlace es `{APP_FRONTEND_BASE_URL}/{locale}/reset-password?token=…`; el idioma sale de una lista cerrada (`es`, `en`) y por omisión es `es`. El nombre del usuario se escapa antes de entrar al HTML.
- Configuración: `RESEND_API_KEY`, `RESEND_FROM` (dominio verificado en Resend). Sin ellas no se envía nada y se avisa en el log.

### D5. Límites

- Por IP: el limitador existente (3 cada 15 min).
- Por correo destino: 3 por hora, llave = SHA-256 del correo normalizado; evita llenar el buzón de alguien rotando de IP.
- Canje por IP: 10 cada 15 min.
- Hereda el hallazgo de ADR-0037: la IP sale de la primera entrada de `X-Forwarded-For`.

### D6. Auditoría

`PASSWORD_RESET_REQUESTED`, `PASSWORD_RESET_SUCCESS` (durables) y `PASSWORD_RESET_FAILED`. Migración `V2026_12_13_01` amplía la restricción de `audit_logs`. Ningún token, enlace, correo ni contraseña aparece en logs ni en `toString`.

## Consequences

- Hace falta un dominio verificado en Resend y las dos variables en Render antes de que el correo llegue en producción.
- El frontend arma `/reset-password`: no manda el token a analítica, usa `Referrer-Policy: no-referrer` y lo quita de la URL al leerlo.
- Pendiente: probar la llave real de Resend en vivo, verificación de correo (otro stub) y la plantilla de correo con marca.
