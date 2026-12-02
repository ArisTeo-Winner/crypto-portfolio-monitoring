# ADR-0037: Límite de peticiones para los endpoints públicos de acciones

**Status:** Proposed
**Date:** 2026-11-19
**Deciders:** Aristeo (owner)
**Módulos:** `marketdata` (endpoints de acciones) y `shared` (resolución de la IP del cliente).
**Relacionado:** [[ADR-0033]] (cierre retenido y último conocido), [[ADR-0035]] (memoria de símbolos desconocidos), [[ADR-0036]] (precio cripto); convención de rate limiting del CLAUDE.md (`AbstractRequestRateLimiter`).

## Context

**Los endpoints de acciones son públicos y no tienen límite.** `SecurityConfig` permite sin sesión todo `/api/v1/marketdata/**`, y `JwtRequestFilter` lo trata como público. En `StockDataController` hay tres endpoints que consultan a proveedores de pago:

| Endpoint | Llega a | Caché |
|---|---|---|
| `GET /api/v1/marketdata/stock?symbol=` | `StockQuoteOrchestrator.getLatest`: EODHD, TwelveData, AlphaVantage, Massive | `stockPrices`, 15 min |
| `GET /api/v1/marketdata/stock/historical/{symbol}/{date}` | `getHistorical`: la misma cadena | `historicalPrices` |
| `GET /api/v1/marketdata/stock/time-series` | Proveedor de series | Según el adaptador |

Cualquiera, sin sesión, puede pedir símbolos inventados y obligarnos a recorrer la cadena, gastando cuota con cada petición. La memoria del ADR-0035 abarata un símbolo **repetido**, pero inventar uno nuevo sigue costando. El precio de cripto (`/api/v1/crypto/{symbol}/price`) ya tiene `CryptoPriceRateLimiter` (60/min por cliente); los de acciones no tienen nada.

**Cómo llama el frontend (verificado en `crypto-portfolio-monitoring-frontend`):**

- El **navegador** llama directo al backend (`env.apiBaseUrl` + ruta, en `lib/api/client.ts`), no pasa por el BFF de Vercel. Por eso la IP que llega es la del usuario, y no la de Vercel compartida por todos.
- `getAssetPrice` llama `/marketdata/stock` con `auth: true` (manda el Bearer si hay sesión), pero el backend ignora ese token en rutas públicas.
- **Ráfaga legítima más grande:** la página de mercados pide en paralelo (`Promise.all`) 6 acciones y 2 ETF curados más las acciones y ETF del portafolio del usuario, con `staleTime` de 2 min. Un usuario con 10 posiciones genera unas 20 peticiones al cargar la página. El modal de transacciones y el detalle de una posición piden un símbolo a la vez.

**Hallazgo de seguridad al revisar la infraestructura existente.** `HttpRequestClientKeyResolver` (lo usan los 11 limitadores) y `AuditLogService.extractClientIp` toman la **primera** IP de `X-Forwarded-For`. Ese valor lo controla el cliente. Los proxies (el balanceador de Render y, si lo hay delante, Cloudflare) **agregan** la IP real al final de la cabecera; no borran lo que mandó el cliente. Si así se comporta Render (falta verificarlo, ver Action Items), un atacante que mande `X-Forwarded-For: <IP inventada distinta cada vez>`:

- Evade **todos** los límites actuales: login, registro, recuperación de contraseña, precio cripto, búsqueda de activos.
- Falsea la IP que se guarda en las sesiones y en la auditoría (regla 2 de sesiones del CLAUDE.md).

Un límite nuevo por IP no protege nada mientras esto siga así. Por eso este ADR lo incluye.

## Decision

### 1. Resolución confiable de la IP del cliente (prerrequisito, en `shared`)

`ClientIpResolver` reemplaza la lógica duplicada de `HttpRequestClientKeyResolver` y `AuditLogService.extractClientIp`, como exige el CLAUDE.md ("hacerlo en un solo lugar y reutilizar"). Tiene una estrategia configurable:

| `security.client-ip.strategy` | Regla | Cuándo usarla |
|---|---|---|
| `rightmost-xff` (+ `security.client-ip.trusted-hops`, por defecto `1`) | Toma la IP que está `trusted-hops` posiciones desde la **derecha** de `X-Forwarded-For`; la parte izquierda la escribe el cliente y se ignora | Detrás de proxies que agregan la IP al final |
| `header` (+ `security.client-ip.header`, p. ej. `CF-Connecting-IP` o `True-Client-IP`) | Usa una cabecera que el proxy **sobrescribe** siempre | Si Render garantiza una cabecera así |
| `remote-addr` | `request.getRemoteAddr()` | Local y tests |
| `first-xff` | Comportamiento actual | Solo como transición; registra un WARN al arrancar |

La estrategia de producción se fija **después** de la verificación del Action Item 1. `HttpRequestClientKeyResolver` y `AuditLogService` delegan en `ClientIpResolver`; los 11 limitadores existentes quedan protegidos sin tocarlos uno por uno.

### 2. Límite por cliente

`StockQuoteRateLimiter extends AbstractRequestRateLimiter`, con namespace `stock-quote`, en `marketdata/infrastructure/inbound/rest/security/`. Se llama con `validateOrThrow(request)` al inicio de los tres endpoints de acciones, que comparten **una** cuota por cliente.

| Propiedad | Valor por defecto | Razón |
|---|---|---|
| `security.stock-quote-rate-limit.enabled` | `true` (`false` en tests) | Convención del CLAUDE.md |
| `security.stock-quote-rate-limit.max-attempts` | `120` | 6 veces la ráfaga legítima más grande (unas 20) |
| `security.stock-quote-rate-limit.window-seconds` | `60` | |
| `security.stock-quote-rate-limit.block-seconds` | `300` | Pasado el límite, el cliente espera 5 min. Frena el barrido de símbolos sin castigar el uso normal |

La clave del cliente es la IP de `ClientIpResolver`. La cuota no se separa por usuario autenticado porque el backend no valida el token en estas rutas, y usar el `sub` de un token sin validar dejaría inventar cuotas nuevas.

### 3. Tope global (contra la rotación de IP)

Un atacante con muchas IP (o IPv6, que da miles por conexión) puede quedarse bajo el límite por cliente en cada una. Un segundo limitador con la misma clase y namespace `stock-quote-global` usa una clave fija (`all`) para **todas** las peticiones de esos endpoints:

| Propiedad | Valor por defecto |
|---|---|
| `security.stock-quote-global-rate-limit.max-attempts` | `600` |
| `security.stock-quote-global-rate-limit.window-seconds` | `60` |

Orden: primero el límite por cliente y después el global, para que las peticiones que ya rechazó el primero no gasten el tope de todos. Si el tope global se alcanza, los endpoints públicos de acciones responden 429 a todos durante la ventana. Lo que ve el usuario en su portafolio **no** depende de estos endpoints: `/me/portfolio` y la tarea de cada 5 minutos llaman a la cadena por dentro.

### 4. Respuesta

`TooManyStockQuoteRequestsException(retryAfterSeconds)`, mapeada en `StockDataExceptionHandler` con `ApiProblemDetailsFactory.toRateLimitedResponse`: **429**, RFC 9457 (`application/problem+json`) y cabecera `Retry-After`, igual que el precio cripto y el estado del mercado.

### 5. Métricas

`security.rate_limit.rejected{namespace=stock-quote|stock-quote-global}`. Un `stock-quote-global` distinto de cero indica un ataque distribuido o que el tope ya quedó chico para el tráfico real.

## Options Considered

### Opción A: Límite por IP confiable + tope global, sobre la infraestructura existente (elegida)

| Dimensión | Evaluación |
|---|---|
| Complejidad | Baja: `AbstractRequestRateLimiter` + `RedisRateLimitStore` ya existen; el resolutor de IP es una clase |
| Costo | Ninguno adicional (Redis ya está) |
| Protección | Corta el barrido desde una IP y acota el gasto total ante rotación de IP |
| Familiaridad | Mismo molde que los 11 limitadores actuales |

### Opción B: Exigir sesión en los endpoints de acciones

**Pros:** el límite sería por usuario y no habría tráfico anónimo.
**Contras:** rompe la demo pública y la página de mercados sin sesión, y la creación de cuentas también es pública (el registro tiene su propio límite). Se puede revisar más adelante; no resuelve el gasto por sí sola.

### Opción C: Limitar solo las consultas que no salen de caché

**Pros:** es lo que de verdad cuesta: un símbolo popular en caché no gasta cuota.
**Contras:** el controlador tendría que saber si hubo acierto de caché o si el símbolo ya estaba marcado (ADR-0035), es decir, conocer detalles del orquestador. Queda como mejora si el tope global estorba al tráfico legítimo.

### Opción D: Límites en el borde (Cloudflare o Render)

**Contras:** el plan gratuito de Render no ofrece reglas de límite configurables, y no hay un Cloudflare propio delante. Descartada por ahora.

## Trade-off Analysis

- **El tope global puede negar el servicio a usuarios legítimos durante un ataque.** Se acepta: el daño queda acotado a la página de mercados y a los precios del modal, el portafolio sigue funcionando, y la alternativa (sin tope) es gastar la cuota de proveedores de la que dependen todos.
- **120/min y bloqueo de 5 min.** Más bajo castigaría a quien recarga la página de mercados con muchas posiciones. Más alto, o sin bloqueo, deja barrer unos 7,000 símbolos por hora desde una sola IP.
- **Una cuota compartida por los tres endpoints.** Es más simple y suficiente: el frontend solo usa `/stock`. Si algún día usa `historical` o `time-series` en volumen, se separan.
- **Arreglar la IP afecta a toda la aplicación.** Es el cambio de mayor impacto de este ADR, y también el que más valor tiene: hoy ningún límite basado en IP es confiable. Si la estrategia se configura mal (por ejemplo, `trusted-hops` mayor que el número real de proxies), todos los clientes compartirían la IP de un proxy. Por eso se verifica primero y se deja configurable.

## Consequences

- **Más fácil:** el gasto de proveedores por tráfico anónimo queda acotado; los límites de login y registro dejan de ser evadibles; las IP de sesiones y auditoría vuelven a ser confiables.
- **Más difícil:** un usuario legítimo detrás de una IP compartida (oficina, NAT de operador) comparte la cuota; con 120/min es improbable que lo note.
- **Por revisar después:**
  - Limitar por costo real (Opción C) si el tope global llegara a estorbar.
  - Limitar `/api/v1/marketdata/bmv/historical/**`, `/fx/usdmxn` y `/banxico/**`, que también consultan a proveedores y son públicos.
  - De paso se detectó que `StockDataController` responde 400 y 404 con texto plano, no con Problem Detail como pide el CLAUDE.md. Es independiente de este ADR.

## Action Items

**Antes de escribir código:**

1. [ ] **Verificar qué IP ve el backend en Render.** Agregar temporalmente un log DEBUG (solo en un despliegue de prueba) de `X-Forwarded-For`, `X-Real-IP`, `CF-Connecting-IP`, `True-Client-IP` y `remoteAddr`, y hacer una petición con `X-Forwarded-For: 203.0.113.7` falso. Con eso se elige la estrategia y el número de `trusted-hops`. Sin esta verificación no se cambia la estrategia de producción.

**Implementación:**

2. [ ] `ClientIpResolver` en `shared` con las cuatro estrategias y tests (cabecera falsa a la izquierda ignorada; `trusted-hops` 1 y 2; cabecera ausente → `remoteAddr`).
3. [ ] `HttpRequestClientKeyResolver` y `AuditLogService.extractClientIp` delegan en él; actualizar los tests de los limitadores existentes y de sesiones afectados.
4. [ ] `StockQuoteRateLimiter` (por cliente, con bloqueo) y el limitador global; llamada en los tres endpoints de `StockDataController`.
5. [ ] `TooManyStockQuoteRequestsException` y su mapeo en `StockDataExceptionHandler` (429 + `Retry-After` + Problem Detail).
6. [ ] Propiedades en `application.properties` (con variables de entorno) y `false` en `application-test.properties`.
7. [ ] Tests: `@WebMvcTest` del 429 con `Retry-After`; unitario del orden por cliente → global; IT con Redis del bloqueo de 5 min; prueba de que un `X-Forwarded-For` falso no da una cuota nueva.

**Cierre:**

8. [ ] Avisar al frontend: los endpoints de acciones pueden responder 429 con `Retry-After`; la página de mercados debería mostrar "precio no disponible" en lugar de un error.
9. [ ] `./mvnw spotless:apply`, las pruebas del cambio, `AuthNoSecretsInLogsUnitTest` y `mvn test "-Dtest=*CredentialsIT"`.
