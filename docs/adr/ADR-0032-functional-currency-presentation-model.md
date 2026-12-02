# ADR-0032: Moneda de la posición — cada posición se lleva y se valúa en la moneda en que se compró

**Status:** Accepted (revisión 2, aprobada 2026-11-21; la revisión 1 del 2026-11-13 solo corregía el costo). F0 y F1 implementados sin commit.
**Date:** 2026-11-21
**Deciders:** Aristeo Ortiz (dueño del producto y del backend)
**Módulos:** `portfolio` (valuación, presentación, histórico), `marketdata` (precio por bolsa, FX), `asset` (identidad de listados), `statementimport` (importadores GBM), `transaction` (ledger)
**Relacionados:** ADR-0009 (costo en base USD al FX de la fecha de compra; **queda reemplazado**), ADR-0010 (moneda de presentación, no sumar entre monedas; **se amplía**), ADR-0011 (splits), ADR-0017 (FX **fiscal**, otra convención), ADR-0024 (dividendos automáticos), ADR-0034 (histórico diario inmutable), ADR-0040 (identidad FIGI + MIC + moneda; F3 precio por bolsa), ADR-0041 (búsqueda por listado; XMEX "solo cotización")

> Referencia de producto: Snowball Analytics, traído por el dueño como estándar (capturas del 13.11.2026).

## Context

### Lo que ve el usuario

El comprobante de GBM dice **"Emisora MELI N, Compra, 1 título, $31,562.38 MXN"**. Es una compra en la BMV, en pesos, de la emisora `MELI` serie `N` (clave de pizarra `MELIN`). Hoy la app:

1. **La registra como `MELI`**, el ticker de NASDAQ. El ticker del comprobante se pierde.
2. **La valúa con el precio de NASDAQ en dólares**, aunque ya tenemos el precio de la BMV en pesos (DataBursatil, cada 5 minutos).
3. **Le calcula mal la ganancia.** La ganancia real es de +2,236 MXN (+7.1 %), pero la app muestra cerca de −600 MXN.

### Por qué pasa (verificado en el código, 2026-11-21)

**El motor de portafolio solo sabe contar en dólares.**

- **Costo.** `PortfolioService.applySnapshot` y `applyPerformanceSnapshot` convierten cada compra en pesos a dólares con el tipo de cambio de ese día (`toBaseCurrency(…, usdMxnRateOn(tradeDate))`, ADR-0009). `total_invested` y `average_price_per_unit` quedan en dólares.
- **Precio.** `CurrentAssetPriceResolver.equityPrice(symbol, mic)` manda cualquier acción a la cadena de EUA por ticker. Las bolsas con ruteo propio (Londres) se quedan **sin precio**, porque "la valuación todavía asume dólares". Por eso XMEX es "solo cotización" (ADR-0041 §4): rutearla dejaría sin precio todas las compras en pesos.
- **Presentación.** `MoneyPresentationConverter.toDisplay` multiplica **todo** (costo y valor) por el tipo de cambio **de hoy**.
- **Precio de la BMV.** `HybridQuoteService.refreshAllMxnPortfolios` guarda el precio de la BMV en `market_price_snapshot` cada 5 minutos, pero **la valuación nunca lo lee**.

Así, el costo de una compra en pesos da la vuelta pesos → dólares (tipo de cambio de la compra) → pesos (tipo de cambio de hoy). El factor `FX_hoy / FX_compra` (18.7 / 17.19 ≈ +8.8 %) infla el costo y borra la ganancia.

### Otros defectos que salieron al revisar

| # | Defecto | Dónde | Efecto |
|---|---|---|---|
| 1 | La posición se identifica solo por símbolo | `portfolio_entry` UNIQUE (`user_id`, `asset_symbol`) | NVDA comprada en pesos (SIC, 2 títulos) y NVDA en dólares (dividendos) caen en la misma fila, que mezcla monedas |
| 2 | La ganancia realizada agrupa lotes solo por símbolo | `RealizedGainsQueryService.key` = `assetType:symbol` | Una venta en dólares podría consumir un lote comprado en pesos y restar pesos de dólares |
| 3 | Los dividendos de una posición del SIC llegan en USD | ADR-0024 (feed de EUA) | En el SIC, GBM paga el dividendo en pesos. Hoy NVDA tiene 5 dividendos en USD contra una compra en MXN |
| 4 | Splits, dividendos y eventos corporativos se buscan por símbolo | `SplitFactors.splitsOf(stockSplitPort, symbol)`, `DividendSyncService.sync(ticker)` | Funcionan porque el SIC se registra con el ticker de EUA. Si se registra `MELIN`, dejan de encontrarlo |
| 5 | El parche de hoy traduce `MELI N` → `MELI` | `BmvIssueService` (ADR-0041, sin commit) | Esquiva el problema del motor en lugar de resolverlo, y contradice el comprobante |

El defecto 4 explica por qué se eligió registrar el SIC con el ticker de EUA: era la forma de heredar precio, splits y dividendos. Este ADR separa esas dos cosas.

## Decision

### Principio

**Una posición es un listado concreto: símbolo de su bolsa + bolsa (MIC) + moneda.** Se registra con el ticker del comprobante, se lleva en la moneda en que se compró y se valúa con el precio de su propia bolsa. La conversión a otra moneda se hace solo al presentar, con el tipo de cambio que corresponde a cada cifra.

```
                      Ledger (transaction)  ── inmutable, moneda nativa (ya es así)
                               │
          ┌────────────────────┼─────────────────────────┐
          ▼                    ▼                          ▼
  Posición MELIN·XMEX·MXN   Posición GOOGL·XNAS·USD   Posición SYNT·XLON·GBP
  costo 31,653.90 MXN       costo en USD              costo en GBP
  precio BMV (DataBursatil) precio cadena EUA         precio cadena LSE
          │                    │                          │
          └──────── Presentación (por petición) ──────────┘
             nativo:    cada fila en su moneda
             unificado: costo → base al FX de la fecha de compra
                        valor → base al FX de hoy
             total:     siempre en la base; además, subtotales por moneda
```

### D1. Símbolo = ticker de la bolsa donde se compró

| Comprobante GBM | Hoy | Con este ADR |
|---|---|---|
| `MELI N` (SIC) | `MELI` | `MELIN` |
| `NVDA *` (SIC, serie única) | `NVDA` | `NVDA` |
| `FMTY 14` | `FMTY14` | `FMTY14` |
| `BIMBO A` | `BIMBOA` | `BIMBOA` |
| `WALMEX *` | `WALMEX` | `WALMEX` |

- **Regla única:** emisora + serie, salvo la serie `*`, que se omite. Es la misma clave que muestran el buscador (TwelveData `MELIN·XMEX`, ADR-0041) y DataBursatil (`BmvSeries` pide `T,T*`).
- El importador, la captura manual y el selector del frontend producen el **mismo** símbolo. El frontend ya registra `MELIN` al elegir el renglón `MELIN·XMEX`, así que no necesita cambios.
- `BmvIssueService` deja de decidir el símbolo con OpenFIGI. `GbmIssuer` aplica la regla de arriba sin red. Su verificación del SIC se reutiliza en D6.

### D2. La posición se identifica por usuario + símbolo + moneda

- `portfolio_entry` agrega `position_currency` (la moneda de las compras de esa posición).
- La restricción única pasa a (`user_id`, `asset_symbol`, `position_currency`). NVDA en pesos y NVDA en dólares son dos posiciones.
- `RealizedGainsQueryService.key` agrega la moneda (defecto 2).
- Cripto sin moneda (`currency` NULL en el ledger) toma `USD`, como hoy.

### D3. El costo se lleva en la moneda de la posición

- `applySnapshot` y `applyPerformanceSnapshot` dejan de llamar a `toBaseCurrency`. `total_invested`, `average_price_per_unit`, `last_transaction_price` y el P&L de la fila quedan en `position_currency`.
- **MELI:** costo 31,562.38 + 91.52 = 31,653.90 MXN, igual que el estado de cuenta.
- Los motores FIFO/ACB ya trabajan sobre los montos nativos de cada operación. No cambian.

### D4. El precio sale de la bolsa del listado, en su moneda

- `CurrentAssetPriceResolver.currentPrice` devuelve **monto + moneda** (`Money`), no un `BigDecimal` que se asume en dólares.
- **Acciones con MIC de ruteo propio** (XMEX, XLON) se cotizan con `ListingQuotePort` en su moneda:
  - XMEX: DataBursatil → EODHD `.MX`, en MXN.
  - XLON: en GBP, ya escalado desde peniques.
- **Respaldo del SIC:** si la BMV no tiene precio (sin token, feriado de la BMV con NASDAQ abierto, emisora suspendida), se usa el precio de EUA del mismo valor (D6) × tipo de cambio de hoy. Se marca como **derivado** en el response.
- **Si el precio sale en una moneda distinta a la de la posición** (caso raro: CRCL comprada "en SIC" en USD): se convierte con el tipo de cambio de hoy. Nunca se mezcla sin convertir.
- XMEX pasa de `quote-only-mics` a `routed-mics`. La restricción de ADR-0041 §4 desaparece, porque la valuación ya entiende monedas.
- `PriceUpdateService` guarda `current_value` en `position_currency`.

### D5. Presentación: dos ejes independientes (solo Holdings)

**Regla de tipo de cambio según lo que representa cada cifra** (núcleo de correctitud, se conserva de la revisión 1):

| Cifra | Tipo de cambio al convertir a la base |
|---|---|
| Costo (lo pagado) | El del **día de cada compra** (fijo) |
| Valor actual | El de **hoy** |
| P&L en la base | `valor(FX hoy) − costo(FX compra)` |

**Ejes de presentación:**

- **Moneda base** (MXN/USD, selector del usuario): define el Total.
- **Modo de cada fila:**
  - **nativo:** cada fila en su moneda (GOOGL en USD; MELIN, NVDA y BIMBOA en MXN);
  - **unificado:** todas las filas convertidas a la base con la regla de arriba.
- El **Total es el mismo** en los dos modos. Además se entregan **subtotales por moneda** sin convertir (ADR-0010).

**Cálculo del costo en la base:**

- Se calcula al vuelo desde el ledger, convirtiendo cada compra con el tipo de cambio de su día. El acumulador de `PortfolioService` ya recorre las operaciones, y `fx_rate_daily` cachea cada fecha bajo demanda.
- No se persiste una segunda copia del costo, para que no se desincronice.
- **Si falta el tipo de cambio de una fecha**, se usa el día hábil anterior más cercano y la cifra se marca como estimada. Nunca se convierte con el tipo de cambio de hoy.

**Contrato con el frontend:** el backend entrega ambas representaciones ya calculadas, y el frontend solo elige cuál pintar.

- Los campos son aditivos: `positionCurrency`, `native{cost, value, pnl}`, `base{cost, value, pnl}`, `priceSource` (`LISTING` | `DERIVED_FX`).
- Los nombres exactos se definen en F2.

**El ledger no cambia:** `/me/transactions` ya muestra cada operación en su moneda de ejecución.

### D6. Referencia de EUA para eventos corporativos del SIC

Un valor del SIC (`MELIN·XMEX`) es la **misma clase de acción** que su listado de EUA (`MELI·XNAS`). Comparten splits, dividendos declarados y fusiones.

- `ListingIdentityQueryPort` agrega `referenceTicker(symbol, mic)`. Responde con el ticker de EUA de la misma clase de acción (OpenFIGI `SHARE_CLASS_FIGI` en `exchCode US`, guardado en `security_listing`):
  - `MELIN·XMEX` → `MELI`;
  - `NVDA·XMEX` → `NVDA`;
  - `FMTY14·XMEX` → vacío, porque es una emisora mexicana.
- Es la regla del SIC que hoy vive en `BmvIssueService`, verificada en vivo, ahora con otro propósito.
- La usan:
  - los splits (`SplitFactors`);
  - la sincronización de dividendos (ADR-0024);
  - los eventos corporativos (ADR-0014);
  - el respaldo de precio de D4;
  - el respaldo del histórico de D7.
- Sin referencia, esos procesos se saltan la posición como hoy. No inventan un ticker.

### D7. Histórico en la moneda de la posición

- **Serie diaria de un listado XMEX:** cierre de la BMV (EODHD `{TICKER}.MX`, guardado en el histórico inmutable de ADR-0034, porque el plan gratuito da 20 llamadas al día).
- **Respaldo del SIC:** cierre de EUA de la referencia (D6) × tipo de cambio de ese día.
- **Gráfica en la base:** la serie nativa se convierte día por día con el tipo de cambio de cada día.
  - **Implementado para la gráfica total** en [[ADR-0044]] F1 (2026-11-28): con base MXN, la serie de la BMV y la de los bonos en pesos se usan sin convertir; las de USD se llevan a pesos con el FIX de cada día, y el punto de hoy con el tipo de cambio de hoy. Con base USD es al revés. La gráfica de un activo sigue en la moneda de su posición.

## Options Considered

### A. Moneda de la posición + precio de su bolsa + ticker del comprobante (elegida)

| Dimensión | Evaluación |
|---|---|
| Complejidad | Alta: toca el motor de valuación, la presentación, el histórico y una migración de datos |
| Correctitud | Costo y P&L cuadran con el estado de cuenta, en la moneda del broker |
| Generalidad | Sirve para N monedas: Londres (GBP) queda listo cuando exista su tipo de cambio (ADR-0040 F4b) |
| Consistencia | Un solo símbolo por listado en importador, captura manual y buscador |

**Contras:** dos convenciones de tipo de cambio en la presentación (día de compra para el costo, hoy para el valor), más la fiscal de ADR-0017. Hay que nombrarlas distinto en el código.

### B. Parche: no convertir el costo cuando moneda de compra = moneda mostrada

**Pros:** cambio pequeño; arregla el P&L de MELI mostrado en pesos.
**Contras:**
- sigue valuando con NASDAQ × FX;
- no resuelve el modo unificado, ni NVDA en dos monedas, ni `MELI N` → `MELIN`;
- obliga a mantener la traducción de hoy.

**Uso:** solo como mitigación si F1 se retrasa.

### C. Registrar el SIC con el ticker de EUA (lo implementado hoy, sin commit)

**Pros:** splits y dividendos funcionan sin D6.
**Contras:**
- contradice el comprobante;
- no puede tener NVDA en pesos y en dólares por separado;
- sigue sin usar el precio de la BMV;
- requiere OpenFIGI en cada importación.

**Rechazada.**

### D. Status quo

Es el error. **Rechazada.**

## Trade-off Analysis

- **El riesgo está en la disciplina de tipo de cambio, no en el código.**
  - Hay tres convenciones: costo al día de la compra, valor al día de hoy y fiscal al DOF del día hábil anterior (ADR-0017).
  - Cada una tendrá su propio método con nombre explícito (`costFxOn(tradeDate)`, `valueFxNow()`). Ningún `toDisplay` genérico se aplica a todo.
- **Radio de impacto grande.** `PortfolioService` (1,200 líneas), el histórico, el resumen de Total Return, la ganancia realizada y el módulo fiscal leen montos que hoy asumen dólares. Mitigación:
  - fases con pruebas de caracterización antes de tocar cada una;
  - los campos del response son aditivos;
  - la migración se puede reconstruir con el endpoint de reconciliación que ya existe.
- **Dependencia del precio de la BMV.** DataBursatil tiene cuota y horario. Mitigación:
  - el respaldo derivado de D4, marcado en el response;
  - EODHD `.MX` como segunda fuente del ruteo.
- **El SIC puede cotizar en la BMV con poco volumen** y desfasado de NASDAQ. Es el precio real al que el usuario vendería en pesos, así que es el correcto para su posición.

## Consequences

**Más fácil:**

- El P&L por posición cuadra con GBM. Prueba de aceptación: MELI da +2,236 MXN con precio de 33,890.
- El toggle nativo/unificado de Holdings.
- NVDA en pesos y en dólares conviven como posiciones separadas.
- Londres se valúa en cuanto exista el tipo de cambio GBP. El motor ya no es el bloqueo.
- El módulo fiscal recibe costo y valor tipados por moneda.

**Más difícil / a vigilar:**

- Migración de datos (F0): renombrar `MELI` → `MELIN` en las operaciones MXN del SIC y reconstruir `portfolio_entry`.
- Los procesos que buscan por símbolo (splits, dividendos, eventos corporativos) deben pasar por `referenceTicker` cuando la posición es del SIC.
- Los dividendos del SIC deberían registrarse en MXN (defecto 3). Queda fuera de este ADR; se anota como pendiente.

**Lo que se revierte de ADR-0041 (sin commit):**

- `BmvIssueService` ya no decide el símbolo; su regla pasa a D6.
- Se conservan:
  - la traducción `?symbol=MELI&mic=XMEX` → `MELIN` del endpoint de cotización (es compatible y no estorba);
  - el ticker local de `HybridQuoteService`.

**A revisitar:**

- Base de presentación con más de dos monedas (hoy `PresentationCurrency` = USD/MXN).
- La interacción del tipo de cambio de valuación con el fiscal de ADR-0017.

## Action Items

### F0. Identidad de la posición y migración

1. [x] `GbmIssuer.positionSymbol()` + importadores: símbolo = emisora + serie (sin `*`), sin OpenFIGI (2026-11-21).
2. [x] Flyway `V2026_11_21_01` (2026-11-21):
   - `portfolio_entry.position_currency NOT NULL DEFAULT 'USD'`. Las filas existentes quedan en USD porque el motor anterior guardaba todo en dólares; la siguiente reconciliación crea la posición en pesos y borra la de dólares que se quede sin operaciones.
   - La UNIQUE vieja de (`user_id`, `asset_symbol`) se busca por columnas, no por nombre (una tabla creada antes por Hibernate la tiene con otro nombre). Nueva UNIQUE (`user_id`, `asset_symbol`, `position_currency`). Probado en Postgres con una restricción de nombre distinto.
3. [x] Renombre `MELI` → `MELIN` (2026-11-21). No es un SQL fijo: cuando ADR-0040 resuelve el listado mexicano y su ticker local difiere (sin contar el `*` de la serie única), `TransactionListingIdentityService` pasa a ese ticker las operaciones en México del símbolo, reconstruye el portafolio de cada dueño y vuelve a ligar las operaciones a la posición nueva. Funciona igual en local y en producción.
   - Filas mostradas al dueño y aprobadas: en local, solo `a39f70f0-417c-4278-923a-0fb1e9f70081` (MELI, compra 1 a 31,562.38 MXN). NVDA en pesos no cambia.
   - Las llaves de idempotencia de los comprobantes usan el texto original ("MELI N"): reimportar no duplica.
4. [x] `RealizedGainsQueryService.key` con moneda (2026-11-21, `RealizedGainsQueryServiceTest`).

### F1. Costo nativo y precio de su bolsa (corrige el P&L)

5. [x] Costo nativo (2026-11-21): `applySnapshot` ya no convierte. La comisión de la compra entra al costo, como en el estado de cuenta. `applyPerformanceSnapshot` suma en la moneda pedida, cada operación con el tipo de cambio de su día.
6. [x] `CurrentAssetPriceResolver.currentQuote` → `QuotedPrice(monto, moneda, fuente)`, con fuente `MARKET`, `LISTING` o `DERIVED_FX`.
   - XMEX se cotiza por `ListingQuotePort` y pasó a `routed-mics` (`quote-only-mics` queda vacío).
   - Respaldo del SIC: `BmvIssueQueryPort.referenceTicker` (OpenFIGI, misma clase de acción en EUA cuyo ticker es el inicio de la clave) × tipo de cambio de hoy.
   - Bonos y `USDMXN` cotizan en la moneda de sus compras (MXN). Londres sigue sin valuarse hasta tener GBP (ADR-0040 F4b).
7. [x] Conversión (2026-11-21), en clases separadas en lugar de `MoneyPresentationConverter`:
   - `CurrencyConverter.atTradeDate` (lo pagado) y `atToday` (lo que vale hoy);
   - `PortfolioService.costIn` calcula al vuelo, desde el ledger, el costo en otra moneda;
   - `/me/portfolio` y `/{símbolo}` presentan cada fila así;
   - `holdings-performance` y `summary` se calculan directamente en la moneda del usuario, sin multiplicar después.
8. [x] Pruebas: `PositionCurrencyTest` (8) cubre:
   - MELIN +2,236.10 MXN;
   - NVDA MXN/USD como dos posiciones;
   - GOOGL mostrado en MXN;
   - MELIN en USD con su propio rendimiento;
   - desempeño en MXN y en USD;
   - respaldo derivado y emisora mexicana sin derivado.

   Además: `BmvIssueServiceTest` (`referenceTicker`), `TransactionListingIdentityServiceTest` (renombre y `*`) y `OpenFigiCredentialsIT` en vivo (MELIN → MELI, FMTY14 sin referencia).

> **Corrección posterior (2026-11-22):** la migración `V2026_11_21_01` marcó USD todas las filas, pero FOREX y bonos ya guardaban pesos (USDMXN mostraba costo en MXN y valor en USD: pérdida falsa). Se corrige al arrancar, no con SQL: `PositionCurrencyRepairTrigger` busca posiciones que solo existen en otra moneda, reconcilia a su dueño y reenlaza sus operaciones. La reconciliación reutiliza la fila mal marcada (conserva su ID) y un dividendo ya no cuenta como posición. Se apaga con `POSITION_CURRENCY_REPAIR_ENABLED=false`. Cobertura: `PositionCurrencyTest`, `PositionCurrencyRepairServiceTest`, `PositionCurrencyRepairIT`.
>
> **Por decidir:** una venta o transferencia registrada en una moneda distinta de la compra (cripto comprada en MXN y vendida en USD) no descuenta la posición de la compra, porque la posición es símbolo + moneda.

> **Límites conocidos de F1:**
> - Con el mismo símbolo en dos monedas, los puertos por símbolo (`positionOf`, usados por fusiones, escisiones, OPA y quiebra) toman la posición en USD, la del listado de EUA. Los eventos del SIC en pesos son F3.
> - La gráfica histórica de un listado XMEX (`MELIN`) queda sin serie hasta D7/F3.
> - El envelope `presentation.baseCurrency` sigue diciendo `USD`; el contrato nuevo es F2.

### F2. Holdings nativo/unificado

9. [ ] Response aditivo (`positionCurrency`, `native`, `base`, `priceSource`) + subtotales por moneda + Total en la base.
10. [ ] Contrato al frontend, enviado cuando el dueño lo apruebe.

### F3. Histórico y eventos corporativos

11. [ ] Usar `referenceTicker` (ya existe en `BmvIssueQueryPort`, F1) en splits, sincronización de dividendos y eventos corporativos.
12. [ ] Serie diaria XMEX (EODHD `.MX` + almacén de ADR-0034) con respaldo de la referencia × FX del día.
13. [ ] (Pendiente aparte) Dividendos del SIC en MXN.
