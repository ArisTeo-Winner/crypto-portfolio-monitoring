# ADR-0052: Portafolios como Espacios de Trabajo del Usuario (Portfolio Workspaces) — Diseño Backend (F0/F1)

- **Estado:** Aprobado para implementación F1 (F0 cerrado 2026-12-07)
- **Fecha:** 2026-12-07
- **Deciders:** Aristeo Ortiz (dueño de producto y arquitectura), sesión backend Spring Boot
- **Módulos afectados:** `portfolio` (agregado `Portfolio`, CRUD `/api/v1/me/portfolios`, proyecciones acotadas), `transaction` (pertenencia obligatoria a `portfolio_id`, queries acotadas, borrado lógico coordinado, validación de saldo por portafolio), `statementimport` (`portfolioId` destino por job), `user` (`last_active_portfolio_id`, CORS/headers en `SecurityConfig`)
- **Relacionados:** Frontend `ADR-0052-portfolio-workspaces.md`, Frontend `FDRS-portfolio-workspaces.md` (FDR-01..FDR-15), `ADR-0010` (presentación monetaria), `ADR-0014` (Total Return), `ADR-0032` (moneda de posición), `ADR-0040` (identidad del listado), `ADR-0044` (gráficas en moneda base), `ADR-0045` (monto liquidado), `ADR-0046` (resumen diario), `ADR-0050` (fronteras de dominio).

> La numeración `0052` se comparte con el repositorio frontend (`crypto-portfolio-monitoring-frontend/docs/adr/ADR-0052-portfolio-workspaces.md`).

---

## 1. Contexto y cambio conceptual

Hasta diciembre de 2026, el backend trataba al concepto de "portafolio" como un filtro sobre `assetType`:
- `PortfolioService.normalizePortfolioScope` convertía `"STOCKS" → "STOCK"` y `"OVERVIEW" → null`.
- `portfolio_entry` tenía unicidad por `(user_id, asset_symbol, position_currency)`.
- `transaction` colgaba únicamente de `user_id` y `portfolio_entry_id`.

Ese modelo impedía que un usuario tuviera **BTC** en dos espacios independientes (`"Trading"` y `"Largo Plazo"`) con costos promedio independientes, y acoplaba los nombres visibles a tipos de activo del sistema (`CRYPTO`, `STOCK`, `ETF`).

**Decisión fundamental:** Un portafolio es un **espacio de trabajo independiente (`Portfolio Workspace / Collection`)** propiedad de un usuario, con nombre libre que el sistema **nunca interpreta ni traduce**. `Overview` es una **vista virtual consolidada** que suma los portafolios del usuario marcados con `includeInOverview = true`.

---

## 2. Resolución de preguntas abiertas (F0 Sign-off)

### 2.1 Preguntas del FDRS §9 (Backend B1–B5)

| # | Pregunta | Decisión aprobada |
|---|---|---|
| **B1** | Eco del alcance (§2.2) en endpoints que hoy devuelven arreglos desnudos (`/me/portfolio`, `/me/transactions`, `/me/dividends`) | **Opción (a): Header HTTP `X-Portfolio-Scope: overview \| <uuid>`** en todas las respuestas acotadas, expuesto en `Access-Control-Expose-Headers` en `SecurityConfig`. En respuestas objeto (`/summary`, `/history`, `/daily-summary`, `/holdings-performance`, `/assets/{symbol}/history` en `vnd.portfolio.v2+json`), además se incluye `"scope": { "kind": "OVERVIEW" \| "PORTFOLIO", "portfolioId": null \| "<uuid>" }` en el JSON (y el header `X-Portfolio-Scope` también se envía de forma uniforme). |
| **B2** | ¿`change24hPercent` por portafolio en `GET /me/portfolios`? | **Incluido desde F1 en `summary`**. Se calcula usando el resumen diario (`DailySummaryCalculator` / cierres previos disponibles) por portafolio cuando hay datos de cierre previo; si un portafolio no tiene cierre previo válido o carece de posiciones, `change24hPercent` devuelve `null` (nunca falla el listado). `unrealizedPnlPercent` también se devuelve desde F1 con la fórmula canónica unificada (I4). |
| **B3** | ¿Qué grafica `GET /me/portfolio/assets/{symbol}/history` (desajuste de BIMBOA ~$920–$1,160 vs precio $3.82 USD)? | **Confirmado en código (`PortfolioAssetHistoryController` / `GetAssetHoldingsHistoryService`)**: grafica **valor de la posición (`títulos × cierre diario`)** en la moneda base del usuario (`meta.currency`), **no** precio unitario. Por eso 15 títulos × ~61–77 USD (equivalente en MXN convertido con el FIX diario) daban ~$920–$1,160 mientras el precio unitario era ~$3.82 USD. Para cerrar FDR-08, `AssetHistoryEnvelopeResponse.Meta` declara explícitamente `measure: "POSITION_VALUE"` (y alias `valueKind`), `currency` y `scope`. |
| **B4** | Regla temporal sin `portfolioId` en altas (`POST /me/transactions/**`, `/me/broker/gbm/**`) | **Aceptada durante F1–F3**: si `portfolioId` se omite en alta manual o importación (clientes legacy / flag apagado), se asigna el portafolio predeterminado del usuario (`isDefault = true`); si aún no tiene portafolios responde `400 PORTFOLIO_REQUIRED` (R3b). Si `portfolioId = "overview"`, se rechaza con `400 PORTFOLIO_SCOPE_INVALID`. En F4 `portfolioId` será obligatorio (`400 PORTFOLIO_REQUIRED`). Nota: `Idempotency-Key` y `X-Idempotency-Key` se aceptan ambos en CORS y controladores de `/me/portfolios`. |
| **B5** | Retiro del alcance por tipo de activo en `GET /me/portfolio/{scope}/holdings-performance` | **Compatibilidad temporal en F1**: si `{scope}` es `overview` o UUID, se acota al workspace. Si `{scope}` es un `assetType` legado (`CRYPTO`, `STOCK`, `STOCKS`, `ETF`, `ETFS`, `INDEX`, `FIAT`, `CASH`) y `portfolio.legacy-asset-type-scope.enabled=true` (default en F1 hasta F4), conserva el filtro por tipo **solo** en esa ruta y emite `Deprecation: true`. Con la misma propiedad, los alias previos a ADR-0052 `ALL` y `DEFAULT` (sin distinguir mayúsculas) equivalen a `overview`, responden `X-Portfolio-Scope: overview` y también emiten `Deprecation: true`; cualquier otro valor inválido responde `400 PORTFOLIO_SCOPE_INVALID`. Al apagar la propiedad en F4, los `assetType` y los alias `ALL`/`DEFAULT` responden `400 PORTFOLIO_SCOPE_INVALID`. |

### 2.2 Decisiones de producto ADR-0052 §14 (Q1–Q4)

| # | Decisión | Valor aprobado |
|---|---|---|
| **Q1** | Estrategia de backfill en Flyway | **Un portafolio por cada `assetType` existente por usuario** (ej. `"Crypto"`, `"Acciones"`, `"ETFs"`, `"Índices"`, `"Renta fija"`, `"Efectivo"`), en orden canónico, marcando el primero como `is_default = true`. Si un usuario no tiene transacciones, se crea `"Mi portafolio"` (`is_default = true`). |
| **Q2** | Retención de borrado lógico | **30 días (`purge_after = deleted_at + INTERVAL '30 days'`)**, con tarea programada de purga física vencido el plazo. Portafolios en borrado lógico no cuentan para R1, R2 ni R3 y sus transacciones quedan excluidas de todas las lecturas. |
| **Q3** | Importar CSV / Estados de cuenta | El flujo de creación en UI mantiene "Importar CSV (Próximamente)" deshabilitado en paso 1; los endpoints existentes de importación (`/me/broker/gbm/statements`, `/drivewealth-confirmations`, `/import`) aceptan `portfolioId` destino desde F1 (FDR-14). |
| **Q4** | Límite máximo de portafolios por usuario | **50 portafolios activos por usuario** (`MAX_PORTFOLIOS = 50`, R2). |

---

## 3. Arquitectura Funcional y Límites de Módulo (Hexagonal + Spring Modulith)

### 3.1 Ubicación en el módulo `portfolio`

El agregado `Portfolio` y su ciclo de vida viven dentro del módulo existente `portfolio`, respetando la arquitectura hexagonal:

```
com.mx.cryptomonitor.portfolio
├── domain/
│   ├── model/
│   │   ├── Portfolio.java                    # Agregado raíz (entidad JPA)
│   │   ├── PortfolioIconType.java            # GENERATED | EMOJI
│   │   ├── PortfolioIcon.java                # Value Object embebido/serializado (R11)
│   │   ├── PortfolioScope.java               # Sealed/VO: Overview | PortfolioId(UUID)
│   │   ├── PortfolioIdempotencyRecord.java   # Idempotencia R12
│   │   └── PortfolioEntry.java               # Ahora único por (portfolio_id, asset_symbol, position_currency)
│   ├── exception/
│   │   ├── PortfolioNotFoundException.java          # 404 PORTFOLIO_NOT_FOUND
│   │   ├── PortfolioNameTakenException.java         # 409 PORTFOLIO_NAME_TAKEN
│   │   ├── PortfolioLimitReachedException.java      # 409 PORTFOLIO_LIMIT_REACHED
│   │   ├── PortfolioLastOneException.java           # 409 PORTFOLIO_LAST_ONE
│   │   ├── PortfolioScopeInvalidException.java      # 400 PORTFOLIO_SCOPE_INVALID
│   │   └── PortfolioRequiredException.java          # 400 PORTFOLIO_REQUIRED
│   └── repository/
│       ├── PortfolioRepository.java
│       ├── PortfolioIdempotencyRepository.java
│       └── PortfolioEntryRepository.java
├── application/
│   ├── dto/request/
│   │   ├── CreatePortfolioRequest.java
│   │   ├── UpdatePortfolioRequest.java
│   │   ├── ReorderPortfoliosRequest.java
│   │   ├── SetDefaultPortfolioRequest.java
│   │   └── SetLastActivePortfolioRequest.java
│   ├── dto/response/
│   │   ├── PortfolioResponse.java            # + summary, transactionCount, positionCount
│   │   ├── PortfolioListResponse.java        # { items, overview, presentation }
│   │   ├── PortfolioSummarySnapshot.java     # marketValue, currency, change24hPercent, unrealizedPnlPercent
│   │   ├── OverviewSummaryResponse.java      # marketValue, currency, includedCount, totalCount
│   │   ├── PortfolioScopeView.java           # { kind, portfolioId }
│   │   └── PortfolioBreakdownItem.java       # { portfolioId, quantity, marketValue } (FDR-04)
│   ├── port/in/
│   │   ├── PortfolioWorkspaceUseCase.java    # CRUD, reorder, default, restore, last-active
│   │   └── PortfolioLookupPort.java          # Puerto para transaction & statementimport
│   ├── port/out/
│   │   └── PortfolioTransactionLifecyclePort.java  # Soft-delete / restore / count de txs en transaction
│   └── service/
│       ├── PortfolioWorkspaceService.java
│       ├── PortfolioScopeResolver.java
│       └── PortfolioService.java             # Proyecciones acotadas por PortfolioScope
└── infrastructure/inbound/rest/
    ├── PortfolioWorkspaceController.java     # /api/v1/me/portfolios/**
    └── problem/PortfolioExceptionHandler.java
```

### 3.2 Comunicación entre módulos sin romper ArchUnit

- `portfolio` **no importa** entidades ni repositorios de `transaction`, `statementimport` o `user`.
- `portfolio` → `transaction`: usa `TransactionHistoryPort` (ya existente, extendido con métodos acotados por `portfolioId` / `Collection<UUID> portfolioIds` y `portfolioId` en `PortfolioTransactionSnapshot`) y `PortfolioTransactionLifecyclePort` (nuevo puerto `out` en `portfolio` implementado por `TransactionPortfolioLifecycleAdapter` en `transaction.infrastructure.outbound.portfolio`).
- `transaction` → `portfolio`: usa `PortfolioLookupPort` (nuevo puerto `in` en `portfolio`) y `PortfolioEntryPort` / `PortfolioQueryPort` (con `portfolioId`).
- `statementimport` → `portfolio`: usa `PortfolioLookupPort` para validar que el `portfolioId` destino pertenece al usuario antes de encolar y antes de ejecutar cada job en `StatementImportJobWorker`.
- `portfolio` → `user`: usa `UserLastActivePortfolioPort` (`user.application.port.in`) para leer/actualizar/limpiar `users.last_active_portfolio_id` cuando el usuario cambia de contexto o elimina un portafolio.

---

## 4. Modelo de Datos y Migración (Flyway)

### 4.1 Tabla `portfolios`
- `portfolio_id UUID PRIMARY KEY`
- `user_id UUID NOT NULL REFERENCES users(id)`
- `name VARCHAR(40) NOT NULL`
- `icon_type VARCHAR(16) NOT NULL` (`GENERATED` | `EMOJI`)
- `icon_emoji VARCHAR(16)` (nullable, validado contra allow-list R11)
- `color_token SMALLINT NOT NULL` (`1..12`)
- `is_default BOOLEAN NOT NULL DEFAULT FALSE`
- `was_default BOOLEAN NOT NULL DEFAULT FALSE` (para restaurar estrella en `POST /restore`)
- `include_in_overview BOOLEAN NOT NULL DEFAULT TRUE`
- `sort_order INTEGER NOT NULL`
- `created_at TIMESTAMPTZ NOT NULL`
- `updated_at TIMESTAMPTZ NOT NULL`
- `deleted_at TIMESTAMPTZ` (null si activo; borrado lógico R8)
- `purge_after TIMESTAMPTZ` (`deleted_at + 30 days`)
- Índices únicos parciales en Postgres:
  - `uq_portfolios_active_user_name ON portfolios (user_id, LOWER(BTRIM(name))) WHERE deleted_at IS NULL` (R1)
  - `uq_portfolios_active_user_default ON portfolios (user_id) WHERE is_default = TRUE AND deleted_at IS NULL` (R4)
  - `idx_portfolios_user_active_order ON portfolios (user_id, sort_order) WHERE deleted_at IS NULL`

### 4.2 Cambios en tablas existentes
- `users`: columna `last_active_portfolio_id VARCHAR(36) NULL` (UUID o `"overview"`).
- `transaction`:
  - `portfolio_id UUID NOT NULL REFERENCES portfolios(portfolio_id)`
  - `deleted_at TIMESTAMPTZ NULL` (sincronizado con el borrado lógico del portafolio propietario; excluido en todas las consultas activas).
  - Índice `idx_transaction_user_portfolio_active ON transaction (user_id, portfolio_id, transaction_date) WHERE deleted_at IS NULL`.
- `portfolio_entry`:
  - `portfolio_id UUID NOT NULL REFERENCES portfolios(portfolio_id)`
  - Reemplazo del constraint único `(user_id, asset_symbol, position_currency)` por `(portfolio_id, asset_symbol, position_currency)`.
- `statement_import_job`:
  - `portfolio_id UUID NULL` (almacenado por job; nullable por registros históricos ya completados, obligatorio en nuevos jobs tras transición).

### 4.3 Backfill sin pérdida de datos (Q1)
En la migración Flyway `V2026_12_07_01__portfolio_workspaces.sql`:
1. Crea `portfolios`, `portfolio_idempotency_keys`, agrega columnas nullable.
2. Para cada usuario existente con transacciones, crea un portafolio por cada `asset_type` distinto presente en sus transacciones (`CRYPTO → "Crypto"`, `STOCK → "Stocks"`, `ETF → "ETFs"`, `INDEX → "Indices"`, `GOVERNMENT_BOND → "Bonos"`, `FOREX → "Forex"`, `CASH → "Efectivo"`), asigna `is_default = TRUE` al primero según orden canónico, e inserta `sort_order = 0, 1, 2...`.
3. Para cada usuario sin transacciones (o sin portafolios tras el paso 2), crea `"Mi portafolio"` (`is_default = TRUE`, `color_token = 1`, `icon_type = 'GENERATED'`).
4. Asigna `transaction.portfolio_id` y `portfolio_entry.portfolio_id` haciendo join por `(user_id, asset_type)`.
5. Fija `NOT NULL`, FKs e índices parciales únicos.

---

## 5. Reglas de Negocio (R1–R12) e Invariantes (I1–I7)

### 5.1 Reglas de negocio
- **R1 (Nombre):** `trim()`, longitud `1..40`, prohibidos caracteres de control (`\u0000-\u001F`, `\u007F`) y `<` `>`, único por usuario case-insensitive entre portafolios activos (`409 PORTFOLIO_NAME_TAKEN`). Nunca interpretado ni traducido.
- **R2 (Límite):** Máximo `50` portafolios activos por usuario (`409 PORTFOLIO_LIMIT_REACHED`).
- **R3 (Mínimo):** Una vez que el usuario crea su primer portafolio, siempre conserva al menos 1 activo (`409 PORTFOLIO_LAST_ONE` al intentar eliminar el último). No se puede volver a 0 por borrado.
- **R3b (Cuenta nueva sin portafolios, enmienda 2026-12-12):** El backend nunca crea un portafolio automáticamente: ni al registrarse ni de forma perezosa (antes `GET /me/portfolios` y las altas sin `portfolioId` creaban `"Mi portafolio"`). Una cuenta nueva responde `items: []` y el frontend muestra el onboarding "crea tu primer portafolio" (patrón CoinMarketCap / Google Finance). Sin portafolios, un alta manual o una importación sin `portfolioId` responde `400 PORTFOLIO_REQUIRED` y no registra nada. El primer portafolio creado queda `isDefault = true`; si llegan dos creaciones simultáneas para una cuenta sin portafolios, el índice `uq_portfolios_active_user_default` rechaza la segunda y el backend la reintenta completa una vez, ya sin estrella (no responde `PORTFOLIO_NAME_TAKEN` por un choque que no es de nombre). Los usuarios que ya existían conservan el `"Mi portafolio"` del backfill (§4.3). En la base, el trigger de transición B4 (`portfolio_assign_default`, sobre `transaction` y `portfolio_entry`) también creaba `"Mi portafolio"` al insertar una fila sin `portfolio_id` para un usuario sin portafolios; la migración `V2026_12_12_01__portfolio_trigger_no_auto_create.sql` lo reemplaza: sigue asignando el predeterminado si existe y, si no, rechaza la fila (`not_null_violation`, mensaje `PORTFOLIO_REQUIRED`). La migración original `V2026_12_07_01` no se edita.
- **R4 (Predeterminado único):** Si el usuario tiene portafolios activos, exactamente 1 tiene `isDefault = true` (con 0 portafolios no hay predeterminado, R3b). Al eliminar el predeterminado, se promueve el primero por `sortOrder`. Al restaurar con `wasDefault = true`, recupera la estrella y se desmarca el anterior.
- **R5 (Overview virtual):** `"overview"` no es fila en `portfolios`; no puede editarse, eliminarse ni recibir transacciones (`400 PORTFOLIO_SCOPE_INVALID` en escrituras).
- **R6 (Aislamiento por portafolio):** Toda transacción pertenece a exactamente 1 portafolio. Costo promedio, posiciones, P&L realizado, P&L no realizado y dividendos devengados se calculan de manera independiente dentro de cada portafolio.
- **R7 (Consolidación Overview):** Suma posiciones de portafolios con `includeInOverview = true`. El costo promedio consolidado de un instrumento es el ponderado por cantidad abierta (o costo total invertido acumulado / cantidad total abierta) entre los portafolios incluidos.
- **R8 (Borrado lógico y restauración):** `DELETE /me/portfolios/{id}` marca `deleted_at = now()`, `purge_after = now() + 30d`, guarda `was_default`, marca `transaction.deleted_at = now()` en sus transacciones, elimina/reconcilia `portfolio_entry` del portafolio eliminado, renumera `sort_order` de los activos y limpia `last_active_portfolio_id` si apuntaba a él. `POST /restore` revierte todo si cumple R1 y R2 y re-reconcilia las posiciones inmediatamente.
- **R9 (Mover transacciones):** Reservado para P1 (`POST /me/portfolios/{id}/transactions:move`); en `PUT /me/transactions/{id}` (FDR-12), enviar un `portfolioId` distinto al actual responde `400 PORTFOLIO_SCOPE_INVALID`.
- **R10 (Privacidad IDOR):** Toda consulta filtra por `userId` del JWT. Un `portfolioId` inexistente, ajeno o borrado lógico responde `404 PORTFOLIO_NOT_FOUND` (nunca `403`).
- **R11 (Apariencia segura):** `icon.type ∈ {GENERATED, EMOJI}`; si `EMOJI`, debe pertenecer a la lista blanca (`💼, 🏦, 📈, 🌱, 🎯, 🛡️, ⚡, 🏠, 🎓, 🧭, 💎, 🔭`). `colorToken ∈ 1..12`. Nunca URLs ni SVGs.
- **R12 (Idempotencia en creación):** `POST /me/portfolios` exige `Idempotency-Key` (o `X-Idempotency-Key`), almacena hash del payload en `portfolio_idempotency_keys` (TTL 7 días) y responde conflicto `409` si la misma clave llega con payload distinto.

### 5.2 Invariantes de consistencia y fórmula unificada (I1–I7)
- **I1:** `overview.marketValue == Σ summary.marketValue` de portafolios con `includeInOverview = true`.
- **I2:** En cada alcance, `Σ currentValue` (posiciones) == `summary.marketValue` == último punto de `/history`.
- **I3:** En Overview, por cada instrumento: `Σ portfolios[].quantity == totalQuantity` y `Σ portfolios[].marketValue == currentValue`.
- **I4 (Fórmula unificada):**
  - `unrealizedPnlPercent = (unrealizedPnl / openCostBasis) * 100` (0 si `openCostBasis <= 0`), usando el costo abierto en `displayCurrency`.
  - `allTimeProfitPercent` y `totalReturnPercent` conservan su nombre y fórmula sobre `costBasis` histórico acumulado (`totalBuyCostBasis`) en `summary` y `holdings-performance`.
- **I5:** Excluir un portafolio de Overview modifica únicamente Overview, nunca los totales propios del portafolio.
- **I6:** Una consulta acotada a un `portfolioId` jamás filtra ni mezcla datos de otro portafolio.
- **I7:** Todos los montos de una respuesta están expresados en `presentation.displayCurrency`.

---

## 6. Casos de Uso (CU-01 .. CU-13), Flujo UX, Componentes y Estrategia de Navegación

### 6.1 Casos de uso backend (trazables al FDRS)
- **CU-01:** Listar espacios + resumen ligero + total Overview (`GET /api/v1/me/portfolios` — FDR-01, FDR-02, FDR-03).
- **CU-02:** Crear portafolio manual idempotente (`POST /api/v1/me/portfolios` — R1, R2, R11, R12).
- **CU-03 / Navegación:** Consultar holdings, resumen, serie histórica, marcadores, resumen diario, dividendos y transacciones acotados por `?portfolioId=<uuid|overview>` (FDR-04..FDR-09) con eco `X-Portfolio-Scope` + `scope`.
- **CU-04 / CU-05:** Registrar transacción en `portfolioId` (`POST /api/v1/me/transactions/{buy|sell|transfer|dividend}` — FDR-11), validando suficiencia de posición **por portafolio** (`422 INSUFFICIENT_POSITION` con `extensions.available` — FDR-10) y permitiendo el mismo activo en múltiples portafolios con costos independientes.
- **CU-06..CU-09:** Editar metadatos (`PATCH`), reordenar (`PUT /order`), marcar predeterminado (`PUT /default`) e incluir/excluir de Overview (`PATCH`).
- **CU-10 / CU-10b:** Eliminar lógicamente (`DELETE`) con conteo de impacto previo (`transactionCount`) y restaurar (`POST /restore`).
- **CU-11:** Intentar acceder a portafolio ajeno/eliminado → `404 PORTFOLIO_NOT_FOUND` para redirección limpia a Overview.
- **CU-12:** Encolar importación GBM / DriveWealth con `portfolioId` destino (`POST /api/v1/me/broker/gbm/{statements|drivewealth-confirmations|import}` — FDR-14).
- **CU-15:** Persistir y recuperar último contexto activo (`GET /api/v1/users/me` y `PUT /api/v1/me/portfolios/last-active` — FDR-15).

### 6.2 Resumen de interfaz, estados y navegación (alineado con Frontend F2/F3)
- **Navegación lateral persistente (`PortfolioNav` desktop / `PortfolioContextSwitcher` móvil):** muestra `Overview` fijo arriba, luego la lista ordenada (`My Portfolios`) con avatar/emoji, color de paleta, estrella de predeterminado, `marketValue` y `change24hPercent` (P0/P1), búsqueda a partir de 8 elementos, modo edición con menú `⋮` y botón `+ Create Portfolio`.
- **Creación modal en 2 pasos (`CreatePortfolioDialog`):** Paso 1 elige método (`Add Transactions Manually` activo por defecto; `Connect Exchange` y `Import CSV` marcados "Próximamente"). Paso 2 captura `Portfolio Name` (1–40 chars), `Portfolio Icon` (Generado / Emoji allow-list) y `Portfolio Color` (12 tokens) y llama `POST /me/portfolios` con `Idempotency-Key`.
- **Estrategia de navegación y concurrencia:** La URL `?portfolio=<uuid|overview>` gobierna el contexto; al iniciar sesión se resuelve `URL → users.lastActivePortfolioId → defaultPortfolio → overview`. Cada respuesta incluye eco (`X-Portfolio-Scope` / `scope`) para descartar respuestas fuera de orden en cambios rápidos y evitar mezcla entre alcances.

---

## 7. Seguridad (AppSec)

1. **IDOR Prevention (R10):** Todas las queries de repositorio incluyen `AND user_id = :userId` y `deleted_at IS NULL`. Un ID ajeno devuelve `404 PORTFOLIO_NOT_FOUND`.
2. **Stored XSS Prevention (R1):** Los nombres rechazan `<`, `>`, y caracteres de control (`[\u0000-\u001F\u007F]`) vía Bean Validation + dominio; los iconos solo aceptan `GENERATED` o un emoji de la allow-list cerrada; los colores solo enteros `1..12`.
3. **CORS & Headers (`SecurityConfig`):** Se añade `/api/v1/me/portfolios/**` con `hasRole("USER")`, se permite `Idempotency-Key` además de `X-Idempotency-Key`, y se expone `X-Portfolio-Scope` en `Access-Control-Expose-Headers`.
4. **Cache Privacy:** Todos los endpoints de portafolio/transacciones/dividendos devuelven `Cache-Control: private, no-store` o `Cache-Control: private` según corresponda (nunca cacheable en CDN/proxy compartido).
5. **Audit Trail & No Secrets in Logs:** Creación, actualización, eliminación y restauración se registran en `AuditLogService` sin exponer montos ni tokens en logs.
6. **Read-After-Write Consistency (FDR-13):** Toda mutación (alta, edición, borrado de transacción; borrado/restauración de portafolio) reconcilia `portfolio_entry` y `realized_pnl` síncronamente dentro de la transacción de BD antes de responder.
