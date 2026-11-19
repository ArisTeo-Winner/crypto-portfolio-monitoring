# ADR-0035: Precio actual según el tipo de activo y memoria de símbolos desconocidos

**Status:** Accepted (implementado en `fix/asset-type-price-routing`, 2026-11-19)
**Date:** 2026-11-19
**Deciders:** Aristeo (owner)
**Módulos:** `portfolio` (actualización de precios y reconstrucción de posiciones) y `marketdata` (`StockQuoteOrchestrator`).
**Relacionado:** [[ADR-0006]] (FX para valuación multi-moneda), [[ADR-0021]] (cadena con fallback), [[ADR-0033]] (cierre retenido y último precio conocido).

## Context

Logs de producción del 19.11.2026, 04:10 UTC, con el mercado cerrado:

```
TwelveData /eod sin cierre para CETES91 (code 404)
Proveedor eodhd presentó un error temporal ... para CETES91. Intentando fallback.
Proveedor twelvedata reporto simbolo invalido para CETES91. Se detiene el fallback.
No se pudo actualizar el precio de CETES91 (...), se conserva el valor previo
... (igual para ABC261231 y LF270617)
Proveedor twelvedata alcanzó su limite de peticiones ... para USDMXN. Intentando fallback.
Sin precio de proveedores para USDMXN: se sirve el ultimo conocido (alphavantage, obtenido 2026-11-18T08:05)
TwelveData /eod rechazo la consulta (code 429). No se reintenta hasta 05:10:30
```

**Causa (verificada en código):** hay dos lugares que calculan el precio actual de una posición, y ambos mandan todo lo que no es `CRYPTO` a la cadena de cotizaciones de acciones:

- `PriceUpdateService.resolveCurrentAssetPrice` (tarea programada cada 5 min).
- `PortfolioService.resolveCurrentAssetPrice` (al registrar una operación y al reconstruir la posición).

El enum `portfolio.domain.model.AssetType` tiene siete tipos: `CRYPTO`, `STOCK`, `ETF`, `GOVERNMENT_BOND`, `CORPORATE_BOND`, `INDEX` y `FOREX`. Ningún proveedor de acciones cotiza los bonos gubernamentales mexicanos, y el tipo de cambio ya tiene su propia fuente.

**Datos locales (consulta del 19.11.2026; falta confirmar que producción tenga lo mismo):**

| Símbolo | Tipo | Posiciones abiertas | Compras con nominal y vencimiento |
|---|---|---|---|
| ABC261231 | GOVERNMENT_BOND | 1 | 1 |
| CETES91 | GOVERNMENT_BOND | 1 | 1 |
| LF270617 | GOVERNMENT_BOND | 1 | 1 |
| USDMXN | FOREX | 2 | — |

**Lo que ya existe y no se está usando aquí:**

- `FixedIncomeAccrualValuator` + `FixedIncomeSeriesBuilder`: valúan un `GOVERNMENT_BOND` por devengo lineal, del costo al nominal entre la fecha de operación y el vencimiento, sin proveedor externo. **Solo lo usan las gráficas** (`GetPortfolioTotalHistoryService`, `GetAssetHoldingsHistoryService`). Por eso hoy el valor de la tabla de posiciones y el de la gráfica no coinciden para un CETES.
- `FxRatePort.usdMxnRate()` (`CachedFxRateAdapter`): pesos por dólar desde Banxico vía `HybridQuoteService`, con caché de 60 min en `market_fx_snapshot`. Es la misma tasa con la que el sistema convierte el portafolio entre monedas.

**Costo actual:** cada ciclo de 5 minutos, cada bono gasta 2 créditos de TwelveData (`/eod` del ADR-0033 y `/price`), más el intento de EODHD, y siempre falla. Un fallo no se guarda en caché (`@Cacheable` del orquestador no guarda excepciones), así que se repite en cada ciclo. Esos créditos se gastan en ráfaga y topan el límite por minuto de TwelveData; el 429 lo paga después USDMXN, que sí tenía cotización.

**Un riesgo de la cadena actual:** el primer proveedor que dice "símbolo inválido" detiene el fallback (`executeFallback`). Por eso cualquier memoria de símbolos desconocidos debe tener un candado contra falsos positivos (punto 2).

## Decision

### Parte 1 — Una sola regla para el precio actual, según el tipo de activo

Se crea `CurrentAssetPriceResolver` en `portfolio/application/service/`. Es el único lugar que decide de dónde sale el precio actual, y lo usan tanto `PriceUpdateService` como `PortfolioService`; los dos `resolveCurrentAssetPrice` duplicados desaparecen.

| Tipo | Fuente del precio actual | ¿Toca la cadena de acciones? |
|---|---|---|
| `CRYPTO` | `AssetPricePort.getCryptoPriceAmount` (sin cambio) | No |
| `STOCK`, `ETF`, `INDEX` | `MarketDataProvider.getLatest` (sin cambio) | Sí |
| `GOVERNMENT_BOND` | Devengo lineal al día de hoy, con las compras del usuario (`AssetTransactionHistoryPort`) y la misma regla que las gráficas | No |
| `FOREX` con símbolo `USDMXN` | `FxRatePort.usdMxnRate()`: FIX de Banxico (serie SIE `SF43718`); DataBursatil como respaldo | No |
| `FOREX`, cualquier otro par | Sin fuente: vacío, se conserva el valor previo | No |
| `CORPORATE_BOND` | Sin fuente: vacío, se conserva el valor previo | No |
| Tipo desconocido (`AssetType.fromSafe` vacío) | `MarketDataProvider.getLatest`, como hoy (protegido por la parte 2) | Sí |

Reglas:

- **R1. Bonos y divisas nunca entran a la cadena de acciones.** Si su fuente no da precio, el resultado es vacío y cada llamador aplica el respaldo que ya tiene: `PriceUpdateService` conserva el valor previo; `PortfolioService` usa el último precio de operación o el valor guardado.
- **R2. El bono vale lo mismo en la tabla y en la gráfica.** `FixedIncomeSeriesBuilder` expone un método de un solo día (`accruedPriceAt(compras, hoy)`) que reutiliza el cálculo actual. No se escribe una segunda fórmula.
- **R3. Bono sin nominal o sin vencimiento:** vacío y se conserva el valor previo, con un log DEBUG. No se recurre al proveedor de acciones.
- **R4. El devengo cambia una vez al día.** En `PriceUpdateService`, un `GOVERNMENT_BOND` cuyo `lastUpdated` ya es de hoy (en UTC, la misma convención que el valuador) se salta: no hay nada nuevo que calcular y se evita una consulta de operaciones cada 5 minutos.
- **R5. Unidades sin cambio.** Para `USDMXN`, la cadena de acciones ya devolvía pesos por dólar; Banxico devuelve lo mismo. Este ADR no cambia la moneda en que se guarda `currentValue` (eso es del ADR-0032).
- **R6. `PriceUpdateService` también deja de leer `entry.getAssetType()` como texto libre:** usa `AssetType.fromSafe`, así que los alias históricos (`BONOS`, `BOND`) caen en `GOVERNMENT_BOND`.

### Parte 2 — Memoria de símbolos que ningún proveedor conoce

Vive en `marketdata`, dentro de `StockQuoteOrchestrator.getLatest`, para que proteja a todos los llamadores (tarea programada, reconstrucción, endpoints REST).

- **Llave Redis:** `marketdata:quote:unknown:{SYM}`, con valor `{provider, recordedAt}` y TTL `marketdata.quote.unknown-symbol.ttl` (por defecto `PT24H`).
- **U1. Se consulta primero.** Al inicio de `getLatest`, antes del precio retenido y antes de `/eod`. Si la llave existe, se lanza la misma `ExternalProviderInvalidSymbolException` de hoy, sin llamar a nadie. Los llamadores no notan el cambio de contrato: hoy ya reciben esa excepción.
- **U2. Se escribe solo con un "símbolo inválido" explícito**, es decir, cuando `ExternalProviderInvalidSymbolException` sale de la cadena. Un 404 de `/eod`, una respuesta vacía, un 429 o un error temporal **no** cuentan: pueden ser fallas pasajeras de un símbolo válido.
- **U3. Candado contra falsos positivos:** si el símbolo tiene último precio conocido (`marketdata:quote:last:{SYM}`, es decir, se cotizó con éxito en los últimos 7 días), **no** se marca. Se registra un WARN y la métrica `marketdata.quote.unknown-symbol.suspicious`. Un ticker que funcionaba ayer y hoy aparece como inválido lo más probable es que sea un error del proveedor, no un símbolo inexistente.
- **U4. Métricas:** `marketdata.quote.served{source=unknown_symbol_cached}` cada vez que se responde desde la memoria, y `marketdata.quote.unknown-symbol.recorded` cada vez que se marca un símbolo.
- **U5. Interruptor:** `marketdata.quote.unknown-symbol.enabled` (por defecto `true`; `false` en `application-test.properties`, igual que las banderas del ADR-0033).
- **U6. Corrección manual:** borrar la llave de Redis, o esperar las 24 h. No hace falta un endpoint de administración en esta versión.
- **U8. Un solo símbolo canónico** (revisión de seguridad, 2026-11-19): el símbolo se normaliza una vez (`trim` + `toUpperCase(Locale.ROOT)`) y ese mismo valor es la llave de Redis, la llave de la caché `stockPrices` y lo que se manda a los proveedores. Sin esto, `GET /api/v1/marketdata/stock` (público y sin límite de peticiones) permitía que un proveedor que rechazara una variante (`" aapl "`) bloqueara 24 h el ticker válido para todos.
- **U9. Solo símbolos con forma de ticker** (`[A-Z0-9^][A-Z0-9.=-]{0,19}`: AAPL, BRK.B, BF-B, ^GSPC, AMXL.MX, GC=F) consultan o crean marcas; un texto arbitrario recorre la cadena como antes pero no crea llaves.
- **U10. Tope de marcas por ventana** (`marketdata.quote.unknown-symbol.max-per-ttl`, por defecto 1000; contador `marketdata:quote:unknown-count` con el mismo TTL): pasado el tope no se crean llaves nuevas y la consulta se comporta como sin memoria.
- **U7. Fuera de alcance:** `getHistorical` y la cadena de históricos del portafolio (`CachedMarketPriceHistoryAdapter`), que es otra cadena con su propia caché.

### Cómo se reparten el trabajo las dos partes

La parte 1 corrige la causa: bonos y divisas dejan de llegar a la cadena de acciones. La parte 2 es la red de seguridad para lo que quede: errores de captura, tickers deslistados y tipos desconocidos. Con las dos, un símbolo que nadie conoce cuesta como máximo una consulta a `/eod` y un recorrido de la cadena cada 24 h, en lugar de cada 5 minutos.

## Options Considered

### Parte 1

#### Opción A: Elegir la fuente según el tipo de activo en `portfolio` (elegida)

| Dimensión | Evaluación |
|---|---|
| Complejidad | Baja: reutiliza el valuador de devengo y `FxRatePort`, que ya existen |
| Costo | Elimina los créditos que hoy se gastan en bonos y USDMXN |
| Escalabilidad | Una consulta de operaciones por bono y por día (R4) |
| Familiaridad | Los mismos puertos que ya usan las gráficas y la conversión FX |

**Pros:** el valor de la tabla y el de la gráfica coinciden; USDMXN se valúa con la misma tasa con la que se convierte el portafolio; se eliminan dos copias del mismo método.
**Contras:** el FIX de Banxico se publica una vez por día hábil, así que USDMXN se mueve menos durante el día que con TwelveData.

#### Opción B: Agregar "proveedores" de bonos y FX a la cadena de `marketdata`

**Contras:** el devengo necesita las compras del usuario, que son datos de `portfolio`; meterlo en `marketdata` invierte la dependencia entre módulos y la rompería `ModulithVerificationTest`. Además, el orquestador decide por símbolo, no por tipo de activo. Descartada.

#### Opción C: Que la tarea programada solo se salte bonos y divisas

**Contras:** `PortfolioService` seguiría llamando a la cadena al registrar operaciones, y el valor de un CETES quedaría congelado en el de la compra en lugar de devengar. Descartada.

### Parte 2

#### Opción A: Memoria en Redis dentro del orquestador, con candado (elegida)

Sobrevive a que Render duerma la instancia (Redis es externo), se comparte entre instancias y vence sola.

#### Opción B: Marcar en la base de datos (`portfolio_entry` o el catálogo) los símbolos sin precio

**Contras:** requiere migración, necesita una forma de desmarcar a mano y no vence sola; además, el mismo símbolo puede estar en varias cuentas. Descartada.

#### Opción C: Caché en memoria (Caffeine)

**Contras:** se pierde con cada reinicio o cada vez que Render duerme la instancia, y no se comparte entre instancias. Descartada.

#### Opción D: Guardar el "no existe" en la caché `stockPrices` de Spring

**Contras:** `@Cacheable` no guarda excepciones, y su TTL no distingue un precio válido de un "no existe" (la misma razón por la que el ADR-0033 usó llaves propias). Descartada.

## Trade-off Analysis

- **Frescura de USDMXN contra créditos y coherencia.** TwelveData daba un dato intradía, pero compite por cuota con las acciones y ya estaba fallando. Banxico es oficial, no gasta cuota de terceros y es la tasa con la que el sistema convierte entre monedas. Para un saldo en dólares dentro de un portafolio en pesos, la coherencia vale más que la variación intradía.
- **FIX (`SF43718`) contra cierre de jornada (`SF343410`).** Banxico publica dos tipos de cambio diarios en pesos por dólar. El 18.11.2026: FIX 18.6723 y cierre de jornada 18.8456, una diferencia de 0.93 %. Se usa el FIX porque es la tasa oficial de referencia y porque ya es la que el sistema usa para convertir entre monedas (`FxRatePort`) y para el histórico (`fx_rate_daily`, ADR-0009). Si USDMXN se valuara con el cierre de jornada, el saldo en dólares y la conversión del resto del portafolio usarían tasas distintas el mismo día. El cierre de jornada podría mostrarse más adelante como dato informativo, nunca para valuar.
- **Devengo lineal en bonos con cupón.** `LF270617` es un BONDES F, que paga cupón y cotiza cerca de la par; el devengo lineal es una aproximación para él. Se acepta porque las gráficas ya lo valúan así: es preferible un mismo número aproximado en tabla y gráfica que dos números distintos. Una valuación con cupones o con el vector de precios de Banxico sería otro ADR.
- **24 h de memoria contra el riesgo de bloquear un ticker válido.** El candado U3 cubre el caso más probable (un proveedor que se equivoca con un ticker que sí funcionaba). Un ticker nuevo que todavía nadie conoce queda bloqueado como máximo 24 h, igual que hoy, que de todas formas no obtiene precio.

## Consequences

- **Más fácil:** el consumo de TwelveData baja (en el ejemplo, unos 8 créditos inútiles por ciclo pasan a 0); el 429 deja de afectar a los símbolos válidos; los valores de bonos en la tabla y en la gráfica coinciden; los logs de la tarea programada quedan limpios.
- **Más difícil:** un símbolo mal marcado tarda hasta 24 h en volver a consultarse, salvo que se borre la llave a mano.
- **Por revisar después:**
  - Valuación de bonos con cupón (BONDES, BONOS M, UDIBONOS) y de `CORPORATE_BOND`.
  - Otros pares de `FOREX` (por ejemplo, EURMXN) si alguien los registra.
  - Si `INDEX` debe seguir pasando por la cadena de acciones.

## Action Items

**Antes de escribir código:**

1. [ ] Confirmar en producción los tipos de activo de los símbolos del log (la tabla de arriba es de la base local).
2. [ ] *(Hallazgo 2026-11-19: con el token local, EODHD responde **HTTP 402 Payment Required** a todo, incluso `AAPL.US`; es el patrón de cuota diaria agotada o suscripción vencida. Falta confirmar que el token de Render sea el mismo.)* Revisar en los logs de Render qué estado HTTP devuelve EODHD en esos "errores temporales". El adapter convierte en error temporal todo lo que no sea 2xx, 404 ni 429, y `EODHD_API_TOKEN` ya existe en Render, así que la causa es otra. Este ADR no depende de ese hallazgo.

**Parte 1:**

3. [x] `FixedIncomeSeriesBuilder.accruedPriceAt(compras, día)` reutilizando el cálculo actual, con un test que compruebe que da el mismo valor que la serie para ese día.
4. [x] `CurrentAssetPriceResolver` con la tabla de fuentes; tests unitarios por tipo, incluido R3 (bono sin nominal o sin vencimiento) y un `FOREX` distinto de USDMXN.
5. [x] `PriceUpdateService` y `PortfolioService` usan el resolver; se borran los dos `resolveCurrentAssetPrice`. Se agrega R4 (bono ya actualizado hoy).
6. [x] Test: un ciclo de `PriceUpdateService` con un bono y USDMXN no invoca `MarketDataProvider`.

**Parte 2:**

7. [x] Puerto `UnknownSymbolPort` y adaptador Redis (`marketdata:quote:unknown:{SYM}`), con banderas y TTL en `application.properties` y la bandera apagada en `application-test.properties`.
8. [x] `StockQuoteOrchestrator`: U1 (consultar primero), U2 (escribir solo con "símbolo inválido") y U3 (candado), más las métricas U4.
9. [x] Tests unitarios: símbolo marcado no llama a ningún proveedor ni a `/eod`; 404, 429 o error temporal no marcan; un símbolo con último precio conocido no se marca. Test de integración del adaptador Redis con Testcontainers (`redis:7`).

**Cierre:**

10. [x] `./mvnw spotless:apply` y `mvn test "-Dtest=*CredentialsIT"` (no cambia proveedores, pero el CLAUDE.md lo pide para cambios en market data).
