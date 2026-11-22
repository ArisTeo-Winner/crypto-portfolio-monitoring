# ADR-0040: Identidad del valor y soporte de mercados extranjeros (Londres como primer caso)

**Status:** Proposed (F0–F5 implementados para EUA y México en `feature/portfolio-historical-engine`, 2026-11-20; F4b y F5b (Londres) pendientes)
**Date:** 2026-11-20
**Deciders:** Aristeo (owner)
**Módulos:** `marketdata` (proveedores, calendario, FX), `asset` (catálogo), `transaction` (registro, fricción, dividendos), `portfolio` (posiciones, valuación), `tax` (régimen).
**Relacionado:** [[ADR-0012]] (calendarios), [[ADR-0014]] (security master: FIGI, sucesión, `market_status`), [[ADR-0019]] (OpenFIGI: `OpenFigiAdapter`, backfill semanal, `share_class_figi` como llave del instrumento), [[ADR-0016]] (EODHD multi-mercado por sufijo), [[ADR-0017]] (módulo tax), [[ADR-0032]] (moneda funcional), [[ADR-0033]] (último precio conocido), [[ADR-0035]] (memoria de símbolos desconocidos).

## Context

### El incidente que lo destapó (20.11.2026)

```
Proveedor eodhd no devolvio latest quote para SYNT. Intentando siguiente proveedor si existe.
Proveedor twelvedata reporto simbolo invalido para SYNT. Se detiene el fallback.
Proveedor twelvedata declaro inexistente SYNT, que tiene precio reciente; no se marca.
No se pudo actualizar el precio de SYNT (...), se conserva el valor previo
```

Lo que había detrás:

1. **La posición era un dato de prueba.** La transacción se llama `SYNTHETIC TEST HOLDINGS INC COM` (broker DriveWealth, `notes = import:drivewealth:SYNT`) y sale del PDF de prueba `drivewealth-confirmation-sample.pdf`. Quedó en la base local por una verificación del importador en agosto. El ticker coincide por casualidad con dos valores reales.
2. **`SYNT` son dos valores reales y distintos.** En NASDAQ fue **Syntel Inc.** (servicios de TI, USD), dada de baja el 2018-10-10 tras su adquisición; Massive la reporta `active: false`. En la Bolsa de Londres, `SYNT` es **Synthomer plc** (química, cotiza en peniques, GBX). Un ticker solo no distingue entre bolsas ni entre épocas.
3. **Un precio de 2018 pasó por precio de hoy.** En otra consulta, Massive (`/v2/aggs/ticker/SYNT/prev`) respondió con la última barra que existió, el cierre de 40.99 del **2018-10-09**. `MassiveAdapter` tomaba `results[0].c` sin mirar la fecha (`t`). Ese valor se guardó como último precio conocido (ADR-0033) y tuvo dos efectos: la memoria de símbolos desconocidos (ADR-0035) dejó de marcar SYNT, porque "tiene precio reciente", y la posición se valuó en 40.99.

### Lo que existe y lo que falta

El catálogo ya tiene identidad estable desde ADR-0014: `composite_figi`, `share_class_figi`, `isin`, `exchange`, `currency`, `predecessor_*` y `market_status` (que admite `DELISTED`). La migración V2026_10_19_01 dice que el FIGI es la "futura llave canónica". El ADR-0019 ya implementó el poblador: `OpenFigiAdapter` (`POST /v3/mapping`, TICKER + `exchCode`) e `InstrumentIdentityService`, que corre los lunes a las 06:30 y llena `composite_figi`/`share_class_figi` de las filas STOCK/ETF que no los tienen. Base local al 2026-11-20: 9 de 11 acciones y 11 de 11 ETF con FIGI; 0 filas con `isin` o `cik`. Tres límites de ese poblador importan aquí: el `exchCode` está fijo en `US` (`openfigi.default-exch-code`), así que un listado de BMV/SIC o de Londres no resuelve; solo se dispara con el cron semanal, no al registrar una operación; y la respuesta de mapeo de OpenFIGI no trae ISIN, así que la columna `isin` no tiene quién la llene. Pero el catálogo sigue usando `symbol` como llave, y **las posiciones no llevan nada de eso**:

| Tabla | Identidad que guarda hoy |
|---|---|
| `asset_catalog` | `symbol` (llave) + FIGI/ISIN/bolsa/moneda como enriquecimiento |
| `transaction` | `asset_symbol`, más `exchange` y `currency` opcionales (22 de 30 operaciones de acciones en la base local no tienen bolsa) |
| `portfolio_entry` | solo `asset_symbol` |

Además, la parte fiscal y operativa está fija a MX y US en varios puntos. El objetivo del proyecto es operar también en bolsas extranjeras, empezando por Londres:

| Pieza | Hoy | Limitación |
|---|---|---|
| `TaxRegimeResolver` | Deduce la jurisdicción **por la moneda**: MXN→MX (10% cedular), USD→US, otra→`UNSUPPORTED` | Una acción en GBP queda sin régimen. Y la moneda engaña: una acción de EUA por el SIC y otra con un broker extranjero tributan distinto |
| `DividendTaxCalculator` / `DividendTaxRates` | Tasas de US y MX por configuración | No hay tasa por país de origen |
| `GbmFrictionCalculator` | Clase concreta para GBM, sin interfaz | No hay comisiones ni impuestos de operación por broker o mercado (p. ej. el stamp duty británico) |
| `Market` (calendario, ADR-0012) | `US_EQUITY` y `MX_BMV` | No existe Londres (horario, `Europe/London`, festivos) |
| FX (`fx_rate_daily`, Banxico) | Pensado para USD/MXN | No hay GBP→MXN en fechas de operación |
| Proveedores de precio | Ticker solo; EODHD usa el sufijo `.US` por defecto | No hay mapeo de bolsa al formato de cada proveedor (`SYNT.LSE`, `SYNT:LSE`); no se normaliza GBX→GBP |

Hay una dependencia ya registrada: el costo en MXN de lo comprado en otra moneda sale mal por una doble conversión (caso MELI; ADR-0032). Con una tercera moneda el error crece.

## Decision

### F0 — Una cotización vieja no es precio actual *(implementado)*

`QuoteFreshness` (`marketdata/infrastructure/outbound`) define una antigüedad máxima, `marketdata.quote.max-age`, por defecto **P10D**, que cubre fines de semana y feriados largos. `P0D` desactiva el filtro. Los proveedores que fechan su cotización la descartan si es más vieja que ese límite y devuelven vacío, de modo que el orquestador sigue con el siguiente proveedor:

| Proveedor | Campo de fecha |
|---|---|
| Massive `/prev` | `t` (inicio de la barra, ms epoch) |
| EODHD `/real-time` | `timestamp` (s epoch de la última operación) |
| AlphaVantage `GLOBAL_QUOTE` | `07. latest trading day` |
| TwelveData `/price` | no trae fecha; no se filtra (ver F3) |

Una cotización sin fecha se acepta: el filtro solo juzga lo que el proveedor fecha. Como el precio viejo ya no llega al orquestador, no se guarda como último precio conocido y no bloquea la memoria de símbolos desconocidos.

### F1 — Detectar bajas en bolsa

- Cuando el proveedor de referencia reporte el ticker inactivo (Massive `/v3/reference/tickers?ticker=X&active=false` trae `active` y `delisted_utc`), el catálogo pasa a `market_status = DELISTED` y la cadena deja de consultar ese símbolo.
- La posición expone el estado "dada de baja", con su **último precio válido y su fecha**, en lugar de conservar un valor en silencio. Cerrarla (pago en efectivo, fusión, quiebra) usa los flujos de ADR-0014.

### F2 — Identidad del valor en transacciones y posiciones

- **Llave del listado = `composite_figi` + MIC + moneda de cotización.** El ticker queda como dato para mostrar. Ni el ISIN ni el ticker alcanzan solos (ver Options). Se agregan a `transaction` y `portfolio_entry`: `composite_figi`, `mic` (`XNAS`, `XNYS`, `XMEX`, `XLON`…) y `quote_currency`.
- **Dos niveles de identidad, compatibles con ADR-0019:** `share_class_figi` identifica el **instrumento** (une MELI en NASDAQ con MELIN en SIC; sirve para dividendos y corporate actions). `composite_figi` + MIC + moneda identifican el **listado** (dónde y en qué moneda se compró; sirve para precio, FX e impuestos). Una posición guarda los dos.
- **Resolución al registrar:** se reutiliza el `OpenFigiAdapter` de ADR-0019, con el `exchCode` derivado del MIC (XNAS/XNYS→`US`, XMEX→`MM`, XLON→`LN`) en lugar del `US` fijo. La resolución es asíncrona; si no se resuelve, la operación se acepta igual con `review_status` pendiente (la columna ya existe) y estado `figi_status = PENDING`, que ADR-0019 ya proponía.
- **Fuentes:** FIGI primario OpenFIGI; respaldo para EUA, la referencia de tickers de Massive (trae `composite_figi`/`share_class_figi`). ISIN primario el estado de cuenta o confirmación del broker (es el dato del valor que el usuario realmente tiene); respaldo, el perfil de un proveedor de fundamentales, según plan disponible. CIK desde SEC EDGAR (solo EUA).
- **Backfill** de las filas existentes con el mismo resolvedor. Las que no resuelvan quedan en revisión.
- **El catálogo pasa a tener una fila por listado.** Por ejemplo, `(BBG…, XLON, GBX)` para Synthomer y `(BBG…, XNAS, USD, DELISTED)` para Syntel.

#### Cómo quedó implementado F2 (2026-11-20)

Lo que se verificó en vivo y cambió el diseño:

- **OpenFIGI no da la bolsa primaria en EUA.** Sin filtro de bolsa, MELI aparece negociado en `UW` (NASDAQ) y también en `UN` (NYSE), porque así funciona la negociación entre bolsas de EUA. La bolsa primaria sale de la referencia de Massive (`primary_exchange`, p. ej. `XNAS`).
- **El ticker del SIC no siempre es el nuestro.** `MELI` con `exchCode=MM` no existe; en el SIC es `MELIN`, y NVDA es `NVDA*`. Pero la clase de acción es la misma en todos los mercados: buscar `ID_BB_GLOBAL_SHARE_CLASS_LEVEL=BBG001SM32G3` con `exchCode=MM` devuelve MELIN. El resolvedor hace ese segundo paso cuando el ticker no aparece fuera de EUA.
- **`SYNT` con `exchCode=LN` es Synthomer** (`compositeFIGI` BBG000BF6R70); `SYNT` en EUA ya no existe ni en OpenFIGI ni en Massive.

Decisiones de implementación:

- **Tabla `security_listing` en lugar de cambiar la llave de `asset_catalog`.** Cambiar la llave del catálogo de `symbol` a listado tocaba búsqueda, populares, caché Redis y precios a la vez. `security_listing` tiene una fila por listado y se busca por `(ticker, composite_code)`, donde `composite_code` es el mercado compuesto de OpenFIGI (`US`, `MM`, `LN`). Es lo que una operación permite saber siempre a partir de su bolsa y moneda, y es justo el nivel del `composite_figi`. `figi_status` (`PENDING`/`RESOLVED`/`UNRESOLVED`) vive ahí, no en `asset_catalog`. Es la opción que la sección "A revisar" dejaba abierta.
- **`mic` es la bolsa del listado primario.** Puede quedar null en EUA si la operación no dice la bolsa y Massive no está disponible.
- **Reglas para ubicar el listado** (`shared/identity/ListingMarkets`):
  - una operación en MXN de un valor de EUA es del SIC (`MM`/`XMEX`);
  - DriveWealth etiqueta "SIC" pero ejecuta en EUA en dólares, así que "SIC" con USD es `US`;
  - USD sin bolsa es `US`;
  - GBP o GBX es `LN`.
- **No se usó `review_status`.** Pertenece a la fricción (comisión/IVA) y mezclarlo confundiría. Una operación pendiente es la que tiene `composite_figi` null.
- **Flujo.** Pasos al registrar, todos en el punto único de alta (`PortfolioTransactionRegistrationAdapter`):
  1. Se sella sin red el MIC y la moneda de cotización, y el FIGI si el listado ya está resuelto.
  2. Se publica `ListingIdentityRequestedEvent`.
  3. `asset` lo atiende después del commit, en un executor de un hilo (respeta el límite de OpenFIGI), y publica `ListingIdentityResolvedEvent`.
  4. `transaction` sella las operaciones pendientes de ese listado y recalcula sus posiciones.

  Un respaldo al arrancar y diario vuelve a pedir lo que falte; ahí entra el backfill de las filas existentes.
- **Reintentos.** Un error del proveedor se reintenta en 1 h; "nadie lo conoce" espera 1, 2, 4… días, hasta 30.
- **Posiciones.** Siguen siendo una por símbolo. Guardan el listado solo si todas sus operaciones son del mismo; si se compró en NASDAQ y en el SIC, guardan solo el `share_class_figi`. `PortfolioEntry` pasó a `@DynamicUpdate`, para que el recálculo de precios no pise con null la identidad recién sellada.

### F3 — Ruteo de precio por bolsa y moneda de cotización

- Cada proveedor recibe su propio formato, armado a partir de **MIC + ticker** (EODHD `SYNT.LSE`, TwelveData `SYNT:LSE` o `symbol=SYNT&exchange=LSE`, Massive solo EUA). La tabla MIC → formato vive en configuración del adaptador, no en el dominio.
- **Escala de la moneda de cotización:** el catálogo guarda la moneda en que cotiza el listado (`GBX`) y su moneda de liquidación (`GBP`) con factor 0.01. El adaptador convierte en el borde, así que el resto del sistema solo ve GBP.
- TwelveData pasa de `/price` a un endpoint que traiga fecha, para entrar en el filtro de F0.

#### Cómo quedó implementado F3 (2026-11-20)

Lo que se verificó en vivo con SYNT (Synthomer) en Londres:

| Proveedor | Formato | Resultado en plan gratuito |
|---|---|---|
| EODHD `/real-time` | `SYNT.LSE` | ✅ close 102.6, en peniques y sin campo de moneda |
| AlphaVantage `GLOBAL_QUOTE` | `SYNT.LON` | ✅ price 102.6, en peniques |
| TwelveData `/quote` | `symbol=SYNT&exchange=LSE` o `SYNT:LSE` | ❌ HTTP 404 "available starting with the Grow plan" (BMV pide plan Pro) |
| Massive | — | solo EUA |

Decisiones:

- **`ListingQuotePort`** (marketdata `port.out`): `latest(ListingRef(ticker, mic, quoteCurrency))` devuelve `ListingQuote(price, currency, fetchedAt, provider)`, siempre en moneda de liquidación.
- **`ListingQuoteService`** rutea por bolsa:
  - Las bolsas de `marketdata.listing.routed-mics` (por defecto solo `XLON`) tienen su propia cadena.
  - EUA, sin bolsa, y **el SIC** siguen por la cadena de EUA por ticker, sin ningún cambio. El SIC no se rutea todavía: cotizarlo en la BMV necesita el ticker local de `security_listing` (MELIN, NVDA*) y cambia la moneda de valuación, que es el problema de ADR-0032.
- **Formato por proveedor en configuración** (`marketdata.listing.format.<proveedor>=MIC:sufijo`, orden en `marketdata.listing.providers`). `SuffixListingQuoteProvider` envuelve el adaptador existente: reutiliza su consulta, sus errores y el filtro F0, y solo cambia el símbolo.
- **Escala en el borde** (`QuoteCurrencyScale`): GBX/GBp → GBP, ZAc → ZAR, ILA → ILS (÷100). Como EODHD y AlphaVantage no dicen la moneda, la escala sale del `quoteCurrency` del listado; por defecto GBX en Londres. Cuidado: `"GBp".toUpperCase()` es `"GBP"`, así que la subunidad se reconoce antes de normalizar (lo atrapó un test).
- **Redis por listado (4b, parcial).** La cadena por bolsa guarda el último precio en `marketdata:quote:last:{MIC}:{TICKER}`. Ese registro hace de caché por `marketdata.listing.fresh-for` (PT4H), porque los planes gratuitos de Londres dan 20–25 consultas al día, y de respaldo ante un fallo total. Las llaves de EUA siguen por ticker: EUA es el mercado por defecto y migrarlas no corrige nada. La memoria de símbolos desconocidos y la detección de bajas siguen siendo solo de EUA.
- **TwelveData `/price` → `/quote`.** Lee `close` (acepta `price` por compatibilidad) y `datetime` entra al filtro F0. El aviso de plan (HTTP 404 o `code` 404 con "available starting with") ya no se trata como símbolo inexistente, que antes habría marcado el ticker en la memoria de desconocidos.
- **API.** `GET /api/v1/marketdata/stock?symbol=SYNT&mic=XLON` devuelve el precio en GBP con el header `X-Quote-Currency`. Sin `mic`, el endpoint funciona igual que antes.
  - Corrección (2026-11-21): con una bolsa fuera de EUA sin proveedor configurado (hoy `XMEX`) o desconocida, el endpoint responde 404. Antes caía a la cadena de EUA y etiquetaba el precio como USD: el precio de un ticker de EUA presentado como de la BMV. La valuación no cambia: no pide precio por bolsa y el SIC se sigue valuando con el precio de EUA.
  - Actualización (ADR-0041, 2026-11-21): `XMEX` ya tiene proveedor (DataBursatil, EODHD `.MX` de respaldo) y responde en MXN; sigue fuera de `routed-mics`, así que la valuación no cambia.
- **Valuación del portafolio, todavía no.** Una posición de una bolsa ruteada ya no se cotiza con el ticker de EUA, que podría ser otra empresa (el caso SYNT), y conserva su valor previo. Tampoco toma el precio en libras: la valuación asume dólares y sin el tipo de cambio GBP (F4) se sumarían libras como dólares. Se conecta en F4.

### F4 — Calendario y tipo de cambio por listado, EUA y México *(implementado)*

El owner redefinió F4 el 2026-11-20: solo las bolsas de EUA y México. Lo de Londres pasa a F4b.

- **Calendario por bolsa del listado.**
  - `Market.fromMic`: XNAS/XNYS/ARCX/XASE/BATS → `US_EQUITY` (NYSE); XMEX → `MX_BMV`.
  - `MarketCalendarQueryPort.sessionFor(mic, quoteCurrency)` da la sesión del listado: fase, motivo (p. ej. `HOLIDAY`), abierto y próximo cambio.
  - `/me/portfolio` expone `marketSession` por posición (campo nuevo, no rompe el contrato): una posición del SIC sigue el calendario de la BMV y muestra "cerrado por feriado" el Día de Muertos aunque NYSE opere.
  - La hora local de una operación (ADR-0013) toma la zona de la bolsa del listado. Antes, una compra en NASDAQ registrada sin moneda quedaba en UTC.
- **La retención del cierre (ADR-0033) no cambia: sigue con NYSE.** La retención aplica al precio que se consulta, y una posición del SIC se valúa con la cotización de EUA (F3), que sigue el horario de NYSE. Aplicarle el calendario de la BMV congelaría un precio de EUA mientras EUA opera. Cuando el SIC se cotice en la BMV con su ticker local (pendiente de F3), su retención usará la BMV.
- **Festivos.**
  - **2027 sembrados** (V2026_11_20_03) para NYSE (enero–septiembre confirmado con Massive; el resto por regla) y para la BMV.
  - **Calendario de la BMV por reglas** (`BmvHolidayRules`): la BMV opera en días hábiles bancarios, así que sigue los inhábiles de la CNBV. Son los feriados de ley más Jueves y Viernes Santo, el 2 de noviembre, el 12 de diciembre y el 1 de octubre cada seis años; un feriado en fin de semana no se recorre. Las reglas reproducen exactamente los 39 días hábiles sin FIX de Banxico de 2023 a 2026.
  - El sincronizador genera la BMV del año en curso y el siguiente, al arrancar y cada mes, sin red (`marketdata.holiday-sync.mx.enabled`). NYSE sigue con su proveedor.
  - **Corrección:** el seed de 2026 omitió el lunes 2026-11-02 (Día de Muertos). Banxico no publicó FIX y la BMV no operó (EODHD, AMXB.MX), pero el calendario daba la BMV abierta.
- **Tipo de cambio USD/MXN por listado.** `Transaction.pricingCurrency()`: la moneda del precio es la de la operación; si no trae, la de cotización de su listado (F2), solo USD o MXN. La usan el historial que consume `portfolio` (convierte MXN→USD con el FIX de la fecha de operación, ADR-0009), la moneda de la comisión y los dividendos. Una operación de la BMV registrada sin moneda ya se convierte como pesos. En la base local todas las operaciones traen moneda, así que hoy no cambia ningún importe.

### F4b — Calendario de Londres y tipo de cambio GBP *(pendiente)*

- `Market` gana `UK_LSE` (XLON, `Europe/London`, con sus horarios y festivos) en `market_holiday`.
- El tipo de cambio GBP→MXN de las fechas de compra, venta y dividendo usa la serie de Banxico **SF46407** ("Libra esterlina", diaria en días hábiles bancarios; 24.9142 el 2026-11-20). Se verificó en vivo, así que no hace falta cruzar vía USD. Se guarda por fecha en `fx_rate_daily` con ticker `GBPMXN`; la tabla ya admite otros tickers.
- Se conecta `ListingQuotePort` (F3) a la valuación de las posiciones de Londres.

### F5 — Jurisdicción fiscal, retenciones y fricción por mercado

- **Jurisdicción por bolsa y custodia, no por moneda.** `TaxRegimeResolver` recibe el MIC y el tipo de custodia (broker nacional con CFDI o broker extranjero). Se agrega un régimen para acciones extranjeras fuera del esquema de la BMV, cuyas reglas no se escriben en el código.
- **Retención de dividendos por país de origen**, como tabla configurable (país → tasa, y si hay tratado).
- **Fricción por broker o mercado:** `GbmFrictionCalculator` queda detrás de un puerto `FrictionCalculator`, y cada mercado agrega sus cargos, como el impuesto de timbre británico en compras, configurables.
- **Las tasas y reglas concretas** (cómo tributa en México la ganancia de una acción de Londres, si el Reino Unido retiene dividendos, la tasa del stamp duty) **las confirma el contador** antes de convertirse en configuración. Este ADR no fija cifras.

#### Cómo quedó implementado F5 (2026-11-20, solo EUA y México)

El owner fijó el alcance: solo EUA y México, sin tocar ADR-0032 y sin inventar tasas. Londres (régimen de acción extranjera fuera de la BMV, retención británica, stamp duty) pasa a F5b.

- **Jurisdicción por bolsa del listado.**
  - `TaxRegimeResolver.resolve(assetType, currency, mic)`: XMEX → `MX_BOLSA`; XNAS/XNYS/ARCX/XASE/BATS → `US_EQUITY`; otra bolsa → `UNSUPPORTED`. Sin MIC decide la moneda, como antes.
  - Una venta del SIC registrada en dólares ya tributa como bolsa mexicana.
  - El MIC de cada venta llega desde la operación (F2): `PortfolioTransactionSnapshot.mic` → `RealizedGain.mic`.
- **Custodia derivada de la jurisdicción** (`Custody`): a la BMV/SIC solo se llega con un intermediario mexicano (`DOMESTIC_INTERMEDIARY`); un valor operado en EUA queda en custodia en EUA (`FOREIGN_CUSTODIAN`; las operaciones en dólares de GBM pasan por DriveWealth). En el alcance EUA/México custodia y bolsa coinciden. La distinción importa para Londres (broker mexicano con CFDI frente a broker extranjero), que es F5b.
- **Tasas cedulares configurables** (`TaxRates`, `tax.cedular-rate.<REGIMEN>`). Por defecto solo `MX_BOLSA` = 10% (Art. 129, el valor que ya usaba el reporte). El reporte anual agrega por línea `custody` y `requiresReview`. Un régimen sin tasa confirmada, hoy `US_EQUITY`, sale sin impuesto estimado y marcado para revisión.
- **Retención de dividendos por país de origen** (`DividendTaxRates.sourceRateByCountry`, `dividend.tax.source-rate-by-country.<PAIS>`): EUA 10% (W-8BEN, el valor existente) y México 0%.
  - Corrige un error: antes **todos** los dividendos acumulados llevaban 10% de EUA, también los de emisoras mexicanas. En la base local los 18 dividendos son en USD, así que ningún importe cambia.
  - El país sale del listado que paga el dividendo: USD/EUA → `US`, MXN/BMV → `MX`. Un país sin tasa usa la de EUA, como antes, y queda en el log como "requiere revisión".
- **Fricción detrás de un puerto.** `FrictionCalculator` con `BrokerTicket` (tipos `GBM_MX_EQUITY`, `DRIVEWEALTH`, `MANUAL`). `GbmFrictionCalculator` lo implementa sin cambiar sus cálculos, y `FrictionCalculators` elige la calculadora por tipo de comprobante. Un broker nuevo es otra implementación. No se agregaron cargos de mercado: las cuotas SEC/FINRA ya vienen en la confirmación de DriveWealth, y la BMV no tiene cargos aparte del ticket de GBM.
- **ADR-0032 sigue pendiente.** El costo en MXN de lo comprado en otra moneda conserva la doble conversión, y el reporte anual la arrastra.

## Options Considered

### Llave de identidad del listado

| Opción | A favor | En contra |
|---|---|---|
| **A. Ticker solo** (actual) | Simple | Colisiona entre bolsas y épocas (SYNT); cambia con fusiones y De-SPAC |
| **B. Ticker con sufijo de proveedor** (`SYNT.LSE`) | Barato; EODHD ya lo usa | Cada proveedor usa su propio formato; sigue cambiando si cambia el ticker |
| **C. ISIN** | Estándar; muchos estados de cuenta lo traen | Identifica la **emisión**, no el listado: un valor listado en varias bolsas comparte ISIN, y no dice moneda ni bolsa. Las fuentes gratuitas son irregulares |
| **D. composite FIGI + MIC + moneda** (elegida) | Gratuito (OpenFIGI); ya está en el catálogo (ADR-0014); no cambia con el ticker; MIC y moneda fijan el listado | Depende de OpenFIGI para resolver; hay que hacer backfill |

Se elige D, y se guarda el ISIN cuando se tenga (por ejemplo, del estado de cuenta), como dato de verificación.

### Dónde convertir GBX→GBP

- **En el adaptador (elegida):** un solo punto; el dominio nunca ve subunidades.
- **En la valuación:** obliga a recordar la escala en cada cálculo, y es fácil olvidarla en uno.

### Dónde filtrar cotizaciones viejas (F0)

- **En cada adaptador (elegida para F0):** cambio local; no toca el contrato `MarketDataProvider.getLatest → Optional<BigDecimal>`, que usa medio sistema.
- **En el orquestador, con la fecha en el contrato:** más limpio a largo plazo, pero cambia la firma usada por portfolio, catálogo e históricos. Queda como refactor opcional cuando F3 toque los adaptadores.

## Trade-off Analysis

- **Costo contra correctitud:** F2 es la fase cara (migración, backfill, resolvedor externo), pero todo lo demás depende de ella. Sin bolsa y moneda por listado, ni el precio ni el impuesto de un valor extranjero pueden ser correctos.
- **Dependencia externa:** OpenFIGI entra en el registro de operaciones. Se mitiga resolviendo de forma asíncrona y aceptando la operación en revisión cuando OpenFIGI no responde.
- **Secuencia:** F0 y F1 dan valor ya, con el esquema actual. F2–F4 son la base técnica. F5 es lo fiscal, y debe ir después de corregir la doble conversión de costo (ADR-0032).

## Consequences

- **Más fácil:** registrar un mismo ticker en dos bolsas; distinguir un valor vigente de uno dado de baja; agregar una bolsa más (configurar MIC, formato por proveedor, calendario, FX y reglas fiscales); explicar cada precio con su fuente y fecha.
- **Más difícil:** registrar una operación ahora exige bolsa (o resolverla); hay más configuración por mercado; los tests de proveedores necesitan fechas coherentes con su reloj.
- **A revisar:** el refactor del contrato de precio con fecha; si conviene una tabla `security`/`listing` propia en lugar de seguir ampliando `asset_catalog`; las reglas fiscales extranjeras, cada año.

## Preguntas abiertas

1. Con qué broker se operaría en Londres, y si emite CFDI o constancias. Define la custodia en F5.
2. ~~Si Banxico publica una serie diaria GBP/MXN usable, o hay que cruzar vía USD.~~ Resuelta el 2026-11-20: sí, la SF46407.
3. Límites de OpenFIGI sin llave y con llave, para dimensionar el backfill.
4. Las reglas fiscales de F5, a confirmar con el contador.

## Action Items

1. [x] **F0:** `QuoteFreshness` + filtro en `MassiveAdapter`, `EodhdAdapter` y `AlphaVantageAdapter`; propiedad `marketdata.quote.max-age` (P10D; `P0D` en el perfil de test); `StaleQuoteRejectionTest` (11 casos, incluido el de SYNT/Syntel).
2. [ ] Operación: borrar de Redis el `marketdata:quote:last:SYNT` envenenado, y el usuario de prueba `@example.com` con la posición ficticia de la base local.
3. [x] **F1:** detección de bajas. El orquestador avisa a `DelistingDetector` cuando un símbolo se queda sin precio (símbolo inválido o cadena vacía); en un hilo aparte (`delisting-`, 1 hilo, cola de 100), `MassiveTickerReferenceAdapter` consulta `/v3/reference/tickers/{T}` y, si no hay listado vigente, `?ticker=T&active=false` → `delisted_utc`. Si fue dado de baja: `marketdata:quote:delisted:{T}` (TTL P30D; al vencer se reverifica) hace que el orquestador responda "sin precio" sin consultar proveedores, y `SecurityStatusPort.markDelisted(symbol, fecha)` deja el catálogo en `DELISTED` con `delisted_on` (migración V2026_11_20_01). Cada símbolo se verifica a lo más cada P7D (`marketdata:listing:checked:{T}`) y hay tope de 200 verificaciones al día. `/me/portfolio` expone `marketStatus` y `delistedOn` por posición (campos nuevos, no rompen el contrato). Propiedades `marketdata.quote.delisting.*` (apagado en el perfil de test). Tests: `DelistingDetectorTest`, `StockQuoteOrchestratorDelistingTest`, `MassiveTickerReferenceAdapterTest`, `SecurityStatusServiceTest`, `PortfolioEntryPresentationServiceTest`, `DelistedSymbolRedisAdapterIT` y `MassiveTickerReferenceCredentialsIT` (AAPL vigente, SYNT dada de baja el 2018-10-10, contra la API real).
4. [x] **F2** (ver "Cómo quedó implementado F2"):
   - Migración `V2026_11_20_02`: columnas `share_class_figi`, `composite_figi`, `mic` y `quote_currency` en `transaction` y `portfolio_entry`, más la tabla `security_listing` con `figi_status`.
   - `OpenFigiAdapter.map`: lote de 10 consultas por petición (`openfigi.batch-size`), búsqueda por ticker o por clase de acción, y resultado FOUND/NOT_FOUND/ERROR (un 429 no se confunde con "no existe").
   - `MassiveListingReferenceAdapter`: respaldo de FIGI y fuente de la bolsa primaria en EUA.
   - `ListingIdentityResolver`, `ListingIdentityService` (`asset`) y `TransactionListingIdentityService` (`transaction`).
   - Eventos `ListingIdentityRequestedEvent` y `ListingIdentityResolvedEvent` en `shared`.
   - Respaldo al arrancar y diario.
   - Propiedades `listing-identity.*` (apagado en el perfil de test).
   - Tests: `ListingMarketsTest`, `OpenFigiBatchMappingTest`, `MassiveListingReferenceAdapterTest`, `ListingIdentityResolverTest`, `ListingIdentityServiceTest`, `TransactionListingIdentityServiceTest`, `ListingIdentityStampingIT` (Postgres real), `MassiveListingReferenceCredentialsIT` y `OpenFigiListingCredentialsIT` (APIs reales: MELI, MELIN y Synthomer).
4c. [ ] **Pendiente de F2:**
   - **ISIN desde los estados de cuenta.** Los PDF de muestra de GBM y DriveWealth no traen ISIN ni CUSIP; hace falta un estado de cuenta real que lo incluya.
   - **El catálogo y los precios por listado.** `asset_catalog`, las llaves Redis (4b) y el ruteo de precio siguen por ticker hasta F3.
   - **Exponer la identidad en la API.** `/me/portfolio` todavía no expone `compositeFigi`/`mic`/`quoteCurrency`.
4b. [ ] **Redis por listado:** las llaves que hoy usan el ticker solo (`catalog:entry:{SYMBOL}`, `marketdata:quote:last:{SYMBOL}`, la memoria de símbolos desconocidos) pasan a `{MIC}:{TICKER}`, para que SYNT de Londres y SYNT de NASDAQ no compartan caché. Caché de respuestas de OpenFIGI con TTL largo (el FIGI no cambia) y caché negativa corta.
5. [x] **F3** (ver "Cómo quedó implementado F3"):
   - `ListingQuotePort`/`ListingQuoteService`, `SuffixListingQuoteProvider` y `QuoteCurrencyScale`.
   - Propiedades `marketdata.listing.*`.
   - TwelveData con `/quote` y el aviso de plan bien clasificado.
   - Endpoint `?mic=`.
   - `CurrentAssetPriceResolver` no cotiza con el ticker de EUA una posición de bolsa ruteada.
   - Tests: `ListingQuoteServiceTest`, `SuffixListingQuoteProviderTest`, `TwelveDataQuoteEndpointTest`, casos nuevos en `CurrentAssetPriceResolverTest` y `StockDataControllerTest`, `ListingQuoteRoutingIT` (Redis real), `ListingQuoteCredentialsIT` (EODHD y AlphaVantage reales, SYNT en GBP) y `TwelveDataQuoteCredentialsIT`.
5b. [ ] **Pendiente de F3:**
   - Rutear el SIC/BMV con el ticker local (MELIN) cuando se resuelva ADR-0032.
   - TwelveData para Londres si se contrata el plan Grow (parámetro `exchange`, no sufijo).
   - Histórico por bolsa (`/me/portfolio/history` sigue por ticker de EUA).
6. [x] **F4 (EUA y México)** (ver la sección F4):
   - `Market.fromMic`, `MarketCalendarQueryPort` y `marketSession` en `/me/portfolio`; zona horaria de la operación por MIC.
   - `BmvHolidayRules` y la generación de la BMV en `MarketHolidaySyncService`.
   - Migración V2026_11_20_03 con 2027 y la corrección del 2026-11-02.
   - `Transaction.pricingCurrency()`.
   - Tests: `BmvHolidayRulesTest` (contra Banxico 2023–2026), `MarketCalendarQueryServiceTest`, `TransactionPricingCurrencyTest`, más casos nuevos en `MarketHolidaySyncServiceTest`, `PortfolioEntryPresentationServiceTest` y `PortfolioTransactionRegistrationAdapterTest`.
6b. [ ] **F4b (Londres):** `Market.UK_LSE` + festivos XLON; FX GBP→MXN con Banxico SF46407; conectar `ListingQuotePort` a la valuación de las posiciones de Londres (hoy conservan su valor previo).
7. [ ] **Prerrequisito de F5:** corregir la doble conversión del costo en MXN (ADR-0032).
8. [x] **F5 (EUA y México)** (ver "Cómo quedó implementado F5"):
   - `TaxRegimeResolver` por MIC y `Custody`.
   - `TaxRates` configurable, con `custody` y `requiresReview` en el reporte.
   - Retención de dividendos por país de origen.
   - Puerto `FrictionCalculator` con GBM detrás.
   - Tests: `TaxJurisdictionByListingTest`, `DividendOriginWithholdingTest`, `FrictionCalculatorPortTest`, más la regresión de fiscal, dividendos, fricción e importación de estados de cuenta.
8b. [ ] **F5b (Londres):** régimen de acción extranjera fuera de la BMV según la custodia, retención del Reino Unido, stamp duty como cargo de mercado en el puerto de fricción. Tasas confirmadas por el contador.
8c. [ ] **Tasas por confirmar con el contador:** `US_EQUITY` (hoy sin tasa: se reporta para revisión) y la tabla de retención de dividendos por país.
