# ADR-0046: Resumen del día para el usuario final

**Status:** Accepted (2026-11-29, aprobado por el dueño). F1 implementada, sin commit.
**Date:** 2026-11-29
**Deciders:** Aristeo (dueño del backend), en coordinación con la sesión del frontend
**Módulo:** `portfolio` (cálculo y respuesta), `marketdata` (cierres, calendario, tipo de cambio), frontend (pantalla)
**Relacionado:** [[ADR-0010]] (moneda de presentación), [[ADR-0011]] (splits), [[ADR-0034]] (almacén de cierres), [[ADR-0040]] (calendario por bolsa), [[ADR-0044]] (gráfica total en moneda base), [[ADR-0045]] (monto liquidado)

> Este ADR trata de **lo que ve el usuario**: qué preguntas responde la pantalla, qué renglones
> y columnas lleva, cómo se redondea y cómo se explica. Toca la base de datos y la lógica de negocio
> solo en lo necesario para producir esos números.

## Context

### Qué responde hoy la app y qué no

Un inversionista hace dos preguntas distintas:

| Pregunta | ¿La responde la app hoy? |
|---|---|
| "¿Cuánto gano desde que compré?" | ✅ Por posición (`PortfolioEntryResponse.totalProfitLoss`), en el resumen (`/me/portfolio/summary`: `unrealizedPnl`, `realizedPnl`, `totalReturn`, `dividendIncome`) y en la gráfica (`twr`, `mwr`) |
| "¿Cuánto cambió mi cuenta **hoy** y **por qué**?" | ❌ Ninguna respuesta trae el cierre anterior, el cambio del día por posición ni la explicación del cambio |

Verificado en código (2026-11-29): `PortfolioEntryResponse`, `PortfolioSummaryResponse`,
`PortfolioHoldingsPerformanceResponse` y `ReturnMetricsResponse` no tienen ningún campo de cierre
anterior ni de cambio diario (no existe `previousClose`, `dayChange` ni equivalente en `portfolio`).

### Referencia: estado diario de Interactive Brokers

El dueño compartió el estado diario *MTM Summary* de IBKR (cuenta de ejemplo, 26 y 27 de julio de
2017). Separa claramente las dos preguntas: este reporte responde la segunda y otro reporte
(*Realized & Unrealized Performance*) responde la primera. Lo que muestra, verificado al centavo:

**1. Valor de la cuenta por tipo de activo, ayer contra hoy**

| | 26 jul | 27 jul | Cambio |
|---|---|---|---|
| Efectivo | −119,831.53 | −118,785.12 | +1,046.41 |
| Acciones | 270,280.50 | 268,517.75 | −1,762.75 |
| Opciones | 436,111.05 | 434,562.00 | −1,549.05 |
| Intereses devengados | −330.25 | −340.69 | −10.44 |
| **Total** | **586,229.77** | **583,953.94** | **−2,275.83** |

**2. Explicación del cambio:** valor inicial 586,229.77, movimiento de mercado −2,259.27,
intereses −10.44, comisiones −6.12, valor final 583,953.94. Cada centavo del cambio tiene una causa.

**3. Rendimiento del periodo:** −0.39% (= −2,275.83 ÷ 586,229.77; ese día no hubo depósitos).

**4. Detalle por posición:** cantidad, precio y valor de ayer y de hoy. El cambio se divide en
*Position* (por tener el activo desde ayer), *Trading* (por lo operado ese día), *Comm.* y *Other*.
Ejemplo AWK: 2,000 × (80.80 − 81.35) = −1,100.00.

**5. Reglas de presentación observadas:**
- dinero y precios con 2 decimales, aunque la confirmación de la operación traía el precio con 7;
- orden tipo de activo → moneda → símbolo, con subtotales;
- cada total es la suma exacta de los renglones visibles;
- negativos con signo menos;
- botón "?" con explicación en cada sección.

### Lo que ya tenemos para calcularlo

| Insumo | Fuente existente |
|---|---|
| Posiciones a una fecha | Reconstrucción desde transacciones (la misma que usa `/history`) |
| Cierre anterior de acciones/ETF EUA y BMV | `DailyPriceHistoryStore` ([[ADR-0034]]) |
| Cierre diario de cripto | Cadena histórica cripto (velas diarias 00:00–00:00 UTC) |
| Precio actual | El mismo que usa `currentValue` |
| Calendario por bolsa | `MarketCalendarQueryPort` ([[ADR-0040]] F4). Hoy dice si el mercado está abierto; **no** expone "último cierre anterior" |
| Tipo de cambio de ayer y de hoy | FIX por fecha y tipo de cambio de hoy, con la misma regla de [[ADR-0044]] |
| Splits del día | `SplitFactors` ([[ADR-0011]]) |
| Monto liquidado de compras/ventas del día | [[ADR-0045]] (si aún no existe, se usa el camino derivado `total_value ± fee`) |

### Lo que no tenemos

- **Efectivo.** La app registra posiciones, no un saldo de efectivo por cuenta. Una compra aparece
  como dinero que **entra** al portafolio y una venta como dinero que **sale**; en IBKR ambas son un
  cambio entre efectivo y acciones que no mueve el total.
- **Posiciones cortas.** No se manejan; la columna Long/Short de IBKR no aplica.

## Decision

### D1. Una pantalla nueva, "Resumen del día", separada de "Ganancia desde que compré"

No se mezclan las dos preguntas en las mismas columnas. El dashboard conserva lo que tiene (ganancia
contra costo) y suma una tarjeta y una tabla "Resumen del día". En pantalla, el texto de cada
sección lo dice: *"Cambio desde el último cierre"* contra *"Ganancia desde que compraste"*.

### D2. Qué es "ayer" y qué es "hoy" para cada renglón

| Tipo | "Ayer" (referencia) | "Hoy" |
|---|---|---|
| Acción/ETF EUA o BMV | Cierre de la **sesión anterior** de su bolsa, según el calendario de su MIC | Precio actual; si el mercado ya cerró, el cierre de hoy |
| Cripto | Cierre de las 00:00 UTC | Precio actual |
| Bono | Valor devengado al cierre de ayer | Valor devengado hoy |
| Dado de baja (`DELISTED`) | Último precio | El mismo: cambio 0 |

- **Mercado cerrado (fin de semana, festivo, antes de abrir):** se muestra el cambio de la **última
  sesión completa**, con su fecha. No se muestra 0 ni se compara contra un día sin operación.
- Cada renglón dice contra qué se compara: *"desde el cierre del vie 27 nov"* o *"desde las 00:00 UTC"*.
  El total del portafolio dice *"desde el último cierre de cada mercado"*, porque mezcla referencias.
- **Sin cierre anterior** (proveedor caído, activo nuevo sin historia): el renglón muestra
  *"sin cierre anterior"*, se excluye del total del cambio y el total lleva el aviso
  *"incompleto: N posiciones sin cierre anterior"*. Nunca se inventa un cierre.
- **Día de split:** la cantidad y el cierre de ayer se ajustan por el factor ([[ADR-0011]]) para
  que el split no aparezca como ganancia ni pérdida.

### D3. Componentes del cambio, con la misma convención de IBKR

Por posición, en la moneda del listado:

| Componente | Fórmula | En pantalla |
|---|---|---|
| **Por precio** | cantidad de ayer × (precio hoy − cierre de ayer) | "Movimiento de precio" |
| **Por operaciones del día** | compras: cantidad × (precio hoy − precio de compra); ventas: cantidad × (precio de venta − precio hoy) | "Compras y ventas de hoy" |
| **Comisiones** | − comisiones de las operaciones del día | "Comisiones" |
| **Intereses devengados** | solo bonos: devengo de hoy − devengo de ayer | "Intereses devengados" |

Con esta convención, una venta de acciones que ya tenías da en total cantidad × (precio de venta −
cierre de ayer) − comisión, que es lo que de verdad ganaste ese día con ellas.

Además, a nivel de portafolio y solo cuando la moneda base difiere de la del listado:

| Componente | Fórmula | En pantalla |
|---|---|---|
| **Tipo de cambio** | valor de ayer en moneda del listado × (tipo hoy − tipo ayer) | "Efecto del tipo de cambio" |

Los componentes de precio, operaciones, comisiones e intereses se convierten a la base con el tipo
de **hoy**; el efecto cambiario se calcula aparte. Así la suma es exacta:
`V_hoy·T_hoy − V_ayer·T_ayer = (V_hoy − V_ayer)·T_hoy + V_ayer·(T_hoy − T_ayer)`.

Ejemplo (base MXN): 10 AAPL, cierre ayer 230.00 USD, hoy 232.00 USD, tipo ayer 18.50, hoy 18.40.

| Renglón | MXN |
|---|---|
| Valor ayer (2,300.00 × 18.50) | 42,550.00 |
| Movimiento de precio ((2,320 − 2,300) × 18.40) | +368.00 |
| Efecto del tipo de cambio (2,300 × (18.40 − 18.50)) | −230.00 |
| **Valor hoy** (2,320.00 × 18.40) | **42,688.00** |

El usuario ve que AAPL subió 368 pesos, pero el peso se fortaleció y le quitó 230. Este es el
primer paso de la separación del efecto cambiario pendiente en [[ADR-0044]], solo para el día.

### D4. Explicación del cambio (de arriba a abajo)

Como no hay efectivo (ver Context), compras y ventas del día aparecen como dinero que entra y sale:

```
Valor al último cierre                        V_ayer
+ Compras de hoy (monto liquidado)            + C
− Ventas de hoy (monto liquidado)             − S
+ Movimiento de precio                        + P
+ Compras y ventas de hoy                     + O
− Comisiones                                  − F
+ Intereses devengados                        + I
+ Efecto del tipo de cambio                   + X
= Valor ahora                                 V_hoy
```

- **Ganancia del día** = P + O − F + I + X + dividendos cobrados hoy. Los dividendos van como renglón
  aparte, *"Dividendos cobrados hoy"*, porque se cobran en efectivo y no quedan en el valor.
- **Cuadre obligatorio:** el backend verifica que la cascada cierre al centavo. Si queda una
  diferencia, aparece un renglón *"Otros"* con esa diferencia, se registra un `WARN` con el usuario y
  la fecha (sin montos sensibles en el texto libre) y se trata como defecto. No se esconde.
- **Rendimiento del día** = ganancia del día ÷ (valor al último cierre + compras de hoy). Si el
  denominador es 0, no se muestra porcentaje. El texto dice "rendimiento de hoy", no "TWR".

### D5. Tabla por posición: columnas

| Columna | Contenido | Moneda |
|---|---|---|
| Símbolo / Nombre | Ticker del listado y descripción | — |
| Cantidad | Ayer y hoy (difieren solo si hubo operaciones) | — |
| Precio | Cierre de ayer y precio actual | **Moneda del listado** (como lo ve en su broker) |
| Valor | Ayer y hoy | Moneda base |
| Cambio del día | Movimiento de precio, Compras y ventas de hoy, Comisiones, Total | Moneda base |
| % del día | Total ÷ valor de ayer (o ÷ costo de compra si se compró hoy) | — |

Agrupada por tipo de activo → símbolo, con subtotal por grupo y total general. El efecto del tipo de
cambio va en la tarjeta del portafolio, no en cada renglón, para que la tabla se lea en una sola idea.

### D6. Reglas de presentación

1. **Precisión al mostrar ≠ precisión guardada.** Se guarda con la precisión completa
   ([[ADR-0045]]) y se redondea solo al mostrar:

   | Dato | Decimales en pantalla |
   |---|---|
   | Dinero | 2, con separador de miles |
   | Precio ≥ 1 | 2 |
   | Precio < 1 (cripto pequeña) | hasta 6, sin ceros a la derecha |
   | Cantidad de acciones | entera; hasta 4 si es fraccionaria |
   | Cantidad de cripto | hasta 8, sin ceros a la derecha |
   | Porcentaje | 2 |

2. **Los totales son la suma de lo que se ve.** El backend redondea cada renglón a centavos
   (HALF_UP) y calcula subtotales y totales sumando los renglones ya redondeados. Para esta pantalla
   esto **reemplaza** la regla de [[ADR-0010]] de redondear solo la cifra final. Se conserva la otra
   mitad de esa regla: cada importe se convierte de moneda **una sola vez**, a precisión completa,
   antes de redondear.
3. **Signo y color.** Positivo con "+", negativo con "−". El verde o rojo acompaña al signo, nunca lo
   sustituye (accesibilidad).
4. **Lenguaje.** Textos en español llano: "Movimiento de precio", no "MTM"; "Compras y ventas de
   hoy", no "Trading". Cada sección lleva su "?" con una explicación de una o dos frases. Los textos
   viven en el frontend; el backend solo devuelve códigos (por ejemplo `NO_PREVIOUS_CLOSE`).
5. **Estado del dato.** Si el mercado está abierto, el encabezado dice *"al momento, actualizado
   HH:MM"*; si está cerrado, *"al cierre del vie 27 nov"*.

### D7. El cálculo vive en el backend y se expone en un endpoint nuevo

`GET /api/v1/me/portfolio/daily-summary` (requiere `ROLE_USER`; solo datos del usuario autenticado).

- Sin parámetros: la última sesión, o la sesión en curso si hay algún mercado abierto.
- `?date=YYYY-MM-DD` (opcional): el resumen de ese día, calculado al vuelo con las transacciones
  vigentes.

Forma de la respuesta (aditiva; nombres finales en F1):

```
{
  asOf, status: LIVE | CLOSED, complete: bool, missingPreviousClose: [symbol...],
  presentation: { baseCurrency, displayCurrency, fxRate, fxRatePrevious, rateProvider, rateAsOf },
  totals: { previousValue, currentValue, purchases, sales, priceMove, tradingResult,
            commissions, accruedInterest, fxEffect, other, dividendsReceived,
            dayGain, dayReturnPercent },
  groups: [ { assetType, subtotal{...}, rows: [
      { symbol, name, listingCurrency, reference: { kind: PREVIOUS_SESSION | UTC_MIDNIGHT | ACCRUAL,
                                                    date },
        quantityPrevious, quantityCurrent, pricePrevious, priceCurrent,
        valuePrevious, valueCurrent, priceMove, tradingResult, commissions, accruedInterest,
        dayChange, dayChangePercent, flags: [NO_PREVIOUS_CLOSE, SPLIT_TODAY, DELISTED, BOUGHT_TODAY] } ] } ]
}
```

Reglas de arquitectura: el servicio vive en `portfolio/application/service`; el calendario se pide
por puerto a `marketdata`; el controlador no toca repositorios; el DTO es un `record`.

### D8. Fuera de alcance

- **Efectivo** (saldo, depósitos, retiros, intereses de margen). Necesita su propio ADR (registro de
  efectivo por cuenta); hasta entonces compras y ventas se muestran como entradas y salidas.
- **Posiciones cortas** y **derivados** (coherente con [[ADR-0045]] D7).
- **Estados diarios guardados e inmutables** como los de IBKR (ver opción D).
- Temas fiscales ([[ADR-0017]]).

## Options Considered

### Opción A: endpoint nuevo que calcula todo en el backend (elegida)

| Dimensión | Evaluación |
|---|---|
| Complejidad | Media: un servicio y un DTO nuevos, más un método de calendario |
| Costo | Bajo: reutiliza cierres guardados, calendario y tipo de cambio |
| Escalabilidad | Buena: una llamada por pantalla; los cierres de ayer ya están guardados |
| Familiaridad | Alta: mismo patrón que `/history` y `/summary` |

**Pros:** una sola fuente de los números; el cuadre se verifica en el servidor; redondeo y
conversión consistentes con [[ADR-0010]] y [[ADR-0044]]; el frontend solo pinta.
**Cons:** otro endpoint que mantener; al calcularse al vuelo, editar una operación pasada cambia el
resumen de ese día.

### Opción B: agregar `previousClose` y `dayChange` a las respuestas existentes

**Pros:** cambio pequeño; la tabla de posiciones actual gana la columna "cambio del día".
**Cons:** la explicación del cambio (cascada, comisiones, tipo de cambio) quedaría en el cliente;
cada cliente redondea a su manera y los totales pueden no cuadrar. Sirve como complemento (ver F3),
no como solución.

### Opción C: el frontend resta los dos últimos puntos de `/history`

**Pros:** cero backend.
**Cons:** `/history` puede venir reducida en puntos, compara cierres y no el precio actual, no separa
precio, operaciones, comisiones ni tipo de cambio, y no tiene detalle por posición. **Rechazada.**

### Opción D: guardar un estado diario por usuario al cierre (como IBKR)

**Pros:** el resumen de un día pasado no cambia nunca; lectura muy rápida; sirve de comprobante.
**Cons:** proceso programado por usuario y por día, más almacenamiento; una corrección posterior
(edición de [[ADR-0045]] D6) deja el estado guardado desfasado y requiere reversos. Se reconsidera
cuando exista el registro de efectivo y el ADR de correcciones sin edición.

## Trade-off Analysis

- **Explicar contra simplificar.** Una sola cifra de "cambio del día" es fácil de mostrar pero no
  dice por qué. La cascada con cuadre obligatorio cuesta más, pero es lo que da confianza (y lo que
  hace IBKR). Se elige explicar.
- **Al vuelo contra guardado.** Calcular al vuelo refleja siempre las transacciones vigentes y evita
  procesos programados; a cambio, el resumen de un día pasado puede cambiar si se edita una
  operación. Mientras no haya efectivo ni correcciones por reverso, al vuelo es lo correcto.
- **Totales visibles contra redondeo final.** Sumar renglones redondeados puede diferir en centavos
  del total calculado a precisión completa. Para el usuario, que el total sea la suma de lo que ve
  pesa más que ese centavo; por eso D6.2 cambia la regla solo en esta pantalla.
- **Referencias mezcladas.** Un portafolio con cripto (00:00 UTC) y acciones (cierre de su bolsa) no
  tiene un único "ayer". En lugar de forzar uno, cada renglón dice su referencia y el total lo avisa.

## Consequences

- **Más fácil:** el usuario entiende por qué cambió su cuenta hoy, incluido cuánto se debió al tipo de
  cambio; soporte puede explicar cualquier cifra renglón por renglón.
- **Más fácil:** se reutiliza el almacén de cierres ([[ADR-0034]]) para algo visible todos los días.
- **Más difícil:** una pantalla más que mantener alineada con `/summary` y `/history`; el calendario
  debe exponer "sesión anterior" por MIC.
- **A revisar:**
  - registro de efectivo (ADR propio) para mostrar efectivo, depósitos y retiros como IBKR;
  - estados diarios guardados (opción D) cuando existan correcciones por reverso;
  - rango "esta semana" / "este mes" con la misma cascada;
  - si el `WARN` de "Otros" aparece en la práctica, revisar la fuente antes de tolerarlo.

## Action Items

**F1 — Backend** (implementada el 2026-11-29, sin commit)
1. [x] Calendario: `TradingSessionQueryPort.previousSession(market, fecha)` e `isOpenNow(market)`,
   implementados en `TradingSessionQueryService` con el calendario conciliado ([[ADR-0042]],
   [[ADR-0043]]). Se usan junto con `lastCompletedSession` y `tradingToday`, que ya existían.
2. [x] `GetDailySummaryService` en `portfolio`:
   - posiciones de ayer y de hoy desde transacciones, por fecha UTC de la operación;
   - acciones/ETF de un solo mercado: cierres del almacén ([[ADR-0034]], ya ajustados por split) y
     precio en vivo si la sesión de hoy no tiene barra;
   - cripto: velas diarias de la cadena (la del día anterior es el precio de las 00:00 UTC) y precio
     en vivo;
   - bonos: `FixedIncomeSeriesBuilder.accruedPriceAt` de ayer y de hoy;
   - dividendos del día por su efectivo neto ([[ADR-0045]]).
3. [x] Componentes de D3 en `DailySummaryCalculator` (dominio, sin E/S), con el efecto cambiario por
   renglón. La comisión del día se calcula como efectivo − bruto, para que cuadre con el comprobante
   aunque su bruto difiera de cantidad × precio.
4. [x] Redondeo D6.2: cada importe a centavos; el componente principal (precio, o intereses en un
   bono) se obtiene por diferencia, así que solo absorbe el redondeo. Subtotales y total suman
   renglones redondeados. Lo que la fórmula no explica (≥ medio centavo) va a "Otros", con la marca
   `UNEXPLAINED` y un `WARN` sin montos.
5. [x] `GET /api/v1/me/portfolio/daily-summary?date=YYYY-MM-DD` (`ROLE_USER`, limitador de
   `/history`). Respuesta `DailySummaryResponse`: un `fxEffect` por renglón, para que cada renglón
   cuadre aunque la tabla lo muestre solo en la tarjeta. Con `date` de hoy o futura se responde
   "ahora".
6. [x] Pruebas unitarias:
   - `DailySummaryCalculatorTest`: AWK de IBKR (−1,100.00), AAPL en base MXN (+368.00 / −230.00 /
     42,688.00), compra de hoy, venta parcial, neto de DriveWealth que cuadra, bono, sobreventa marcada
     y redondeo;
   - `GetDailySummaryServiceTest`: fin de semana con Thanksgiving (viernes contra miércoles), cierre
     faltante fuera del total, cripto contra 00:00 UTC, base MXN y totales iguales a la suma de
     renglones.
7. [x] Prueba de integración `DailySummaryIT` (Postgres y Redis en contenedores): usuario con base MXN, AWK (EUA, con compra del día con neto del comprobante y dividendo), MELIN (BMV) y BTC (cripto en vivo). Verifica cada componente, los totales y que la cascada cierre; un cierre faltante deja la posición fuera, y sin sesión responde 401. Calendario, cierres, velas, precio en vivo y tipo de cambio de hoy se fijan con mocks, para que no dependa del día ni de la red.

**Pendientes de F1 que conviene saber**
- ~~**Dado de baja (`DELISTED`)**~~ **Resuelto el 2026-11-29:** las acciones y ETF que el catálogo
  marca `DELISTED` (ADR-0040 F1) salen con la marca `DELISTED`. Su precio de ayer y de hoy es el
  último valor válido por título de la tabla de posiciones (`currentValue / totalQuantity`), o el
  precio de su última operación si no hay ese valor. Su cambio es cero y entran al total; no se piden
  cierres para ellas. Pruebas en `GetDailySummaryServiceTest`.
- **Activos sin listado de un solo mercado** (comprado en las dos bolsas, Londres, FOREX): salen con
  `NO_PREVIOUS_CLOSE`. No se inventa un cierre.
- **Nombre del activo:** la respuesta no lo trae; el frontend ya lo tiene en la lista de posiciones.
- **Velas de CoinGecko:** si una cadena etiquetara la vela por su cierre y no por su inicio, el
  "ayer" de cripto se correría un día. Coinbase y Kraken etiquetan por inicio.

**F2 — Frontend**
8. [x] Aviso a la sesión del frontend con el contrato y las reglas de D5 y D6 (enviado el 2026-11-29, con la queryKey `["daily-summary", date, currency]` y su invalidación).
9. [ ] Tarjeta "Resumen del día" (cascada de D4, ganancia y rendimiento del día) y tabla por posición
   (D5), con textos y "?" de D6.4 y encabezado de estado de D6.5.

**F3 — Complementos**
10. [ ] (Opción B como complemento) `dayChange` y `dayChangePercent` en `PortfolioEntryResponse`,
    tomados del mismo servicio, para la columna en la lista de posiciones.
11. [ ] Decidir si se abre el ADR de registro de efectivo.
