# ADR-0036: Cadena de respaldo para el precio actual de cripto

**Status:** Accepted (implementado en `feature/crypto-spot-fallback`, 2026-11-19)
**Date:** 2026-11-19
**Deciders:** Aristeo (owner)
**Módulo:** `marketdata` (implementación de `AssetPricePort`).
**Relacionado:** [[ADR-0021]] (bloqueo geográfico de Binance/Bybit en EE. UU.), [[ADR-0022]] (Kraken con `assetVersion=1`), [[ADR-0023]] (Coinbase CDP para velas), [[ADR-0033]] (último precio conocido en acciones), [[ADR-0035]] (precio actual según el tipo de activo).

## Context

**Hoy el precio actual de cripto tiene una sola fuente.** `AssetPricePort` tiene una única implementación, `CoinMarketCapAdapter` (`/v2/cryptocurrency/quotes/latest`), con caché `cryptoPrices` de 1 minuto y 3 reintentos ante 5xx o tiempo agotado. Si CoinMarketCap falla:

- `PriceUpdateService` conserva el valor previo, que se queda congelado mientras dure la caída.
- `PortfolioService` usa el último precio de compra.
- `GET /api/v1/crypto/{symbol}/price` (`CryptoDataController`) devuelve 502 o 429.

La cripto cotiza 24/7, así que un precio congelado se desvía rápido.

**Consumidores de `AssetPricePort` (verificado en código):** `CurrentAssetPriceResolver` y `PortfolioService` (portafolio), y `MarketDataReactiveService` (endpoint público). Cualquier cambio detrás del puerto los cubre a todos sin tocarlos.

**Un defecto de clasificación que la cadena debe corregir.** `CoinMarketCapAdapter` convierte cualquier 4xx distinto de 400 y 429 (es decir, 401, 402 y 403: llave revocada, plan vencido o cuota mensual agotada) en `CoinMarketCapInvalidParamException`, que es la misma excepción que "símbolo no encontrado". Una cadena ingenua leería "llave vencida" como "este símbolo no existe" y no pasaría al respaldo justo cuando más se necesita.

**Cuota de CoinMarketCap (por verificar con el plan del usuario).** La tarea de cada 5 minutos hace una llamada por cada símbolo cripto: 2 símbolos × 288 ciclos = 576 llamadas al día, más el endpoint público. Si el plan es el Basic gratuito (10,000 créditos al mes), eso se agota antes de fin de mes, y desde ese momento la cripto deja de actualizarse.

**Prueba en vivo del 19.11.2026 (sin llave, desde MX)** con las criptos del portafolio (BNB, HYPE) y otras comunes:

| Símbolo | CoinMarketCap | Kraken `Ticker` | Coinbase `v2/prices/.../spot` |
|---|---|---|---|
| BTC | (llave) | 62,753.70 | 62,733.65 |
| ETH | (llave) | 1,772.03 | 1,771.30 |
| SOL | (llave) | 73.88 | 73.85 |
| BNB | (llave) | 585.13 | 585.35 |
| DOGE | (llave) | 0.0586033 | 0.05863 |
| HYPE | (llave) | 68.80 | 68.64 |
| Inexistente (`ZZZQ`) | — | `EQuery:Unknown asset pair` | HTTP 404 `NotFound` |

Las dos fuentes sin llave cubren todo el portafolio actual y coinciden entre sí con diferencias menores a 0.25 %. Ambas son empresas de EE. UU., así que no tienen el bloqueo geográfico de Binance y Bybit (ADR-0021).

## Decision

### Cadena

`CryptoSpotPriceOrchestrator` implementa `AssetPricePort` (`@Primary`) y consulta en orden:

| Orden | Fuente | Endpoint | Llave | Por qué en ese lugar |
|---|---|---|---|---|
| 1. Primario | **CoinMarketCap** | `/v2/cryptocurrency/quotes/latest?symbol=` | Sí (ya configurada) | La cobertura más amplia, incluidas monedas pequeñas |
| 2. Secundario | **Kraken** | `/0/public/Ticker?pair={SYM}USD&assetVersion=1`, campo `c[0]` (último precio negociado) | No | API estable; ya es proveedor de velas (ADR-0022) con el mismo nombre de símbolo |
| 3. Respaldo | **Coinbase** | `/v2/prices/{SYM}-USD/spot`, campo `data.amount` | No | Contrato mínimo y otra empresa distinta, así que no comparte fallas con Kraken |
| 4. Último recurso | **Último precio conocido** en Redis | `marketdata:crypto:last:{SYM}` | — | Mejor un precio de hace minutos, marcado con su hora, que ninguno |

Reglas:

- **C1. Caché única delante de la cadena.** `cryptoPrices` (1 min) pasa del adaptador de CoinMarketCap al orquestador y guarda la respuesta de cualquier proveedor. Así, un respaldo exitoso tampoco se repite cada segundo.
- **C2. Solo un "no existe" explícito del primario detiene la cadena.** "No existe" es: CoinMarketCap con HTTP 400, o con respuesta exitosa sin datos para el símbolo. CoinMarketCap cubre más que Kraken y Coinbase, así que si él no conoce el símbolo, ellos tampoco. Que Kraken o Coinbase no conozcan un símbolo no detiene nada: solo se pasa al siguiente.
- **C3. Pasan al respaldo:** 401, 402, 403, 429, 5xx, tiempo agotado, integración apagada y cualquier error de red. Para eso se separan las excepciones de CoinMarketCap, sin cambiar las respuestas HTTP del endpoint público:
  - `CoinMarketCapSymbolNotFoundException extends CoinMarketCapInvalidParamException`: el 400 de siempre; detiene la cadena.
  - `CoinMarketCapAccessException extends CoinMarketCapServerException`: el 502 de siempre; para 401, 402 y 403, pasa al respaldo.
- **C4. Último precio conocido.** Cada precio que entregue un proveedor se guarda en `marketdata:crypto:last:{SYM}` (hash con `price`, `asOf`, `provider`), con TTL `marketdata.crypto-spot.last-known.max-age` (por defecto `PT24H`; es más corto que los 7 días de acciones porque la cripto nunca cierra). Si fallan los tres proveedores, se sirve ese precio. El `PriceQuote` lleva su `asOf` y `provider` **originales**: nunca se presenta un precio viejo como si fuera de ahora.
- **C5. Si no hay nada que servir,** se lanza el error del primario, para que el endpoint público responda lo mismo que hoy (502 o 429).
- **C6. Procedencia.** `ProviderId` suma `KRAKEN` y `COINBASE`. El campo `provider` del endpoint público puede traer esos valores nuevos.
- **C7b. Sin reintentos ante 401/402/403** (hallazgo de la implementación): `CoinMarketCapAccessException` hereda de la excepción de servidor, que el adaptador reintenta con espera. Se excluye del reintento: una llave o un plan rechazados no se arreglan reintentando, y cada intento gastaría cuota y retrasaría el respaldo.
- **C5b. Error de red del primario sin nada que servir** (hallazgo de la verificación): se envuelve en `CoinMarketCapServerException`, así el endpoint responde 502 con Problem Detail en lugar de un 500 sin formato (que era el comportamiento previo).
- **C7. Interruptores y tiempos.** `marketdata.crypto-spot.kraken.enabled`, `marketdata.crypto-spot.coinbase.enabled` y `marketdata.crypto-spot.last-known.enabled` (por defecto `true`; en `application-test.properties`, `false` el último precio conocido). Tiempo de espera de 5 s por proveedor. Los respaldos no reintentan: el reintento con espera solo lo hace el primario, como hoy, para que una caída total no tarde demasiado.
- **C8. Métricas.** `marketdata.crypto.served{source=coinmarketcap|kraken|coinbase|last_known}` y `marketdata.crypto.fallback{from=...,reason=...}`. Un `last_known` sostenido o un `fallback{reason=access}` avisan que la llave o el plan de CoinMarketCap requieren atención.

### Estructura

```
marketdata/
├── application/port/out/CryptoSpotPriceProvider.java    # providerName(), latest(symbol): Mono<PriceQuote>
├── application/port/out/LastKnownCryptoPricePort.java
├── application/service/CryptoSpotPriceOrchestrator.java  # @Primary AssetPricePort, caché + C1–C8
└── infrastructure/outbound/
    ├── cmc/CoinMarketCapAdapter.java                     # pasa a CryptoSpotPriceProvider; sin caché propia; excepciones de C3
    ├── kraken/KrakenSpotPriceAdapter.java                # nuevo
    ├── coinbase/CoinbaseSpotPriceAdapter.java            # nuevo, sin JWT
    └── redis/LastKnownCryptoPriceRedisAdapter.java       # nuevo
```

Los adaptadores de velas de Kraken y Coinbase viven en `portfolio` (ADR-0021). Los de precio actual van en `marketdata`, junto a `AssetPricePort`. Se acepta duplicar unas líneas de cliente HTTP para no cruzar módulos.

## Options Considered

### Opción A: CoinMarketCap → Kraken → Coinbase → último conocido (elegida)

| Dimensión | Evaluación |
|---|---|
| Complejidad | Media-baja: dos adaptadores sin llave y un orquestador con el mismo molde que el de acciones |
| Costo | Cero: Kraken y Coinbase públicos no cobran ni piden llave |
| Disponibilidad | Tres empresas independientes, todas utilizables desde EE. UU. |
| Familiaridad | Mismo patrón que `StockQuoteOrchestrator` y que la cadena de velas |

### Opción B: Usar CoinGecko `/simple/price` como respaldo

**Contras:** pide un id (`hyperliquid`), no un símbolo, y varios tokens comparten símbolo, así que hace falta una resolución que puede equivocarse. Además, en las pruebas locales su `/ping` responde 400 con la llave actual. Se queda como fuente de velas, no de precio actual.

### Opción C: Binance o Bybit

**Contras:** responden 451 desde la IP de EE. UU. de Render (ADR-0021). Descartada.

### Opción D: Solo el último precio conocido, sin respaldos

**Contras:** no resuelve una caída larga, como la cuota mensual agotada; el precio se congelaría durante días. Útil solo como último recurso.

### Opción E: Usar Coinbase CDP (el de las velas, con JWT)

**Contras:** depende de una llave ECDSA que hoy no existe (la llave actual es Ed25519). El endpoint `v2/prices` da el precio sin llave. Descartada para precio actual.

## Trade-off Analysis

- **Kraken antes que Coinbase.** El `Ticker` de Kraken es un endpoint central y estable, y ya validamos su forma de nombrar los pares (ADR-0022). `v2/prices` de Coinbase pertenece a la API antigua de la app, con más riesgo de cambiar a largo plazo. Por eso queda tercero, como red de seguridad de un proveedor distinto.
- **Último negociado (`c[0]`) contra punto medio.** Se usa el último precio negociado de Kraken porque es lo que reportan CoinMarketCap y Coinbase. En monedas muy líquidas la diferencia con el punto medio entre compra y venta es mínima.
- **No validar un respaldo contra el otro.** Comparar Kraken contra Coinbase antes de aceptar un precio duplicaría llamadas y latencia a cambio de detectar un caso raro (un precio anómalo de un exchange). Las métricas de C8 permiten revisarlo si llegara a pasar.
- **24 h de último conocido.** Más tiempo daría precios engañosos para un activo que se mueve 24/7. Menos tiempo dejaría sin precio una caída de una noche, que es justo el caso que cubre.

## Consequences

- **Más fácil:** una caída o una cuota agotada de CoinMarketCap ya no congela la cripto; el portafolio, el resumen y el endpoint público siguen mostrando precios actuales.
- **Más difícil:** hay tres contratos externos más que mantener (con sus pruebas de credenciales) y dos valores nuevos en `provider`.
- **Por revisar después:**
  - Pedir todos los símbolos en **una sola** llamada a CoinMarketCap por ciclo (`symbol=BNB,HYPE`): baja el consumo a 1 crédito por ciclo. Es independiente de este ADR, pero alarga la vida de la cuota.
  - Monedas que solo CoinMarketCap conoce: si CoinMarketCap cae, solo tendrán el último precio conocido (24 h).

## Action Items

**Antes de escribir código:**

1. [ ] Confirmar el plan de CoinMarketCap y su consumo actual, y si los 401/402 ya aparecen en los logs de Render.

**Implementación:**

2. [x] Separar las excepciones de CoinMarketCap (C3) sin cambiar el `CryptoDataExceptionHandler`, más un test de que 401, 402 y 403 ya no se confunden con "símbolo no encontrado".
3. [x] `CryptoSpotPriceProvider` y `CoinMarketCapAdapter` como su primera implementación (sin caché propia).
4. [x] `KrakenSpotPriceAdapter` y `CoinbaseSpotPriceAdapter`, con tests de contrato sobre las respuestas reales anotadas arriba (precio, par inexistente, error de servidor).
5. [x] `LastKnownCryptoPriceRedisAdapter` y su IT con Testcontainers (`redis:7`).
6. [x] `CryptoSpotPriceOrchestrator` con C1–C8 y tests: primario sano; primario con 402 → Kraken; Kraken caído → Coinbase; todos caídos → último conocido con su `asOf` original; sin último conocido → error del primario; CoinMarketCap "no existe" → no consulta respaldos.
7. [x] `ProviderId.KRAKEN` y `ProviderId.COINBASE`; avisar al frontend del valor nuevo en `provider`.
8. [x] Pruebas de credenciales: agregar el `Ticker` a `KrakenCredentialsIT` y crear `CoinbaseSpotCredentialsIT` (sin llave; valida el contrato JSON), según el protocolo del CLAUDE.md.

**Cierre:**

9. [x] `./mvnw spotless:apply`, las pruebas del cambio y `mvn test "-Dtest=*CredentialsIT"`.
