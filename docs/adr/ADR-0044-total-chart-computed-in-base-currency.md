# ADR-0044: La gráfica total se calcula en la moneda base del usuario

**Status:** Accepted (opción A, aprobada por el dueño el 2026-11-28: "la operación en MXN no se convierte, la de USD sí, y viceversa"). F1 y F2 commiteadas en 5452c42. F3 (gráfica de un activo en la base, aprobada por el dueño el 2026-12-06 a pedido del frontend) implementada, sin commit.
**Date:** 2026-11-28
**Deciders:** Aristeo Ortiz (dueño del producto y del backend)
**Módulo:** `portfolio` (`GetPortfolioTotalHistoryService`, presentación de series), con el FX de `marketdata` (`FxRateHistoryPort`, `FxRatePort`)
**Relacionado:** [[ADR-0009]] (FX de la fecha de la operación), [[ADR-0010]] (moneda de presentación; **este ADR reemplaza su regla de tasa para la serie histórica**), [[ADR-0032]] (moneda de la posición; D5 y D7), [[ADR-0034]] (almacén de cierres; R6)

## Context

El usuario elige su moneda base en el menú del encabezado (USD o MXN; EUR "No disponible"). Se guarda en `users.preferred_currency` ([[ADR-0010]]). Lo que pide el dueño: con base MXN, las operaciones en USD se convierten a MXN **antes** de armar la gráfica.

### Cómo funciona hoy (verificado en el código, 2026-11-28)

`GET /api/v1/me/portfolio/history` ya responde en MXN cuando el usuario lo eligió, pero convierte **después** de calcular:

1. `GetPortfolioTotalHistoryService` calcula todo en dólares:
   - las series de EUA y cripto vienen en dólares;
   - las de la BMV y los bonos en pesos se pasan a dólares con el FIX de cada día ([[ADR-0034]] R6);
   - el costo de cada operación en pesos se pasa a dólares con el FIX de su fecha ([[ADR-0009]]).
2. `PortfolioPerformancePresentationService.present` multiplica **toda la serie** y las métricas en dólares por el tipo de cambio **de hoy** (`MoneyPresentationConverter`, regla v1 de [[ADR-0010]]).

El resto del dashboard ya no funciona así. El resumen y el desempeño de posiciones (`/summary`, `holdings-performance`) se calculan directamente en la moneda del usuario con `presentComputedIn` ([[ADR-0032]] D5). La gráfica total es la última pieza que convierte con el tipo de cambio de hoy.

### Por qué está mal

Ejemplo con FIX de 20.00 el día de la compra y de 18.00 hoy:

| Posición | Lo que pagó el usuario | Lo que muestra hoy la gráfica en MXN | Error |
|---|---|---|---|
| BIMBOA, comprada en pesos | 1,000 MXN | 1,000 ÷ 20 × 18 = **900 MXN** | El costo de una compra en pesos cambia con el dólar |
| GOOGL, 100 USD | 100 × 20 = 2,000 MXN | 100 × 18 = **1,800 MXN** | Se pierde lo que realmente costó en pesos |

Más consecuencias:
- **Toda la curva se mueve con el dólar de hoy.** Hace un año GOOGL valía en pesos lo que daba el FIX de ese día, no el de hoy. La forma de la curva es la de la serie en dólares escalada, nunca la del patrimonio en pesos.
- **La gráfica y la tarjeta de balance no cuadran.** La tarjeta (`/summary`) calcula el costo con el FIX de cada compra; la gráfica, con el de hoy.
- **El TWR y el MWR salen en dólares** aunque se muestre MXN. Un usuario que mide en pesos no ve el efecto del tipo de cambio en su rendimiento.

## Decision

**La serie total y sus métricas se calculan en la moneda base del usuario desde el principio. No se convierten al final.** Es la misma regla que [[ADR-0032]] D5 ya aplica al resumen, extendida a la gráfica (es la "gráfica en la base" de [[ADR-0032]] D7).

### D1. El motor recibe la moneda base

`GetPortfolioTotalHistoryUseCase.getTotalHistory(userId, range, assetTypes, baseCurrency)`, con `baseCurrency` igual a `USD` o `MXN`. El controlador la resuelve una vez por petición desde `users.preferred_currency`, como hacen `/summary` y `holdings-performance`.

### D2. Cada serie de precios se lleva a la base con el tipo de cambio de su día

| Serie | Moneda de origen | Base USD | Base MXN |
|---|---|---|---|
| EUA y cripto (cadena de proveedores) | USD | sin cambio | × FIX de cada día |
| Acción o ETF de la BMV (almacén, [[ADR-0034]]) | MXN | ÷ FIX de cada día (como hoy) | **sin conversión** |
| Bono en pesos (devengo) | MXN | ÷ FIX de cada día (como hoy) | **sin conversión** |

Reglas del tipo de cambio:
- **Días anteriores a hoy:** el FIX de ese día. En fin de semana o festivo, el anterior (`floorEntry`).
- **Hoy (intradía y punto de hoy):** el tipo de cambio de hoy (`CurrencyConverter.todayUsdMxnRate`). Es el mismo que usa la tarjeta de balance, así que el último punto de la gráfica coincide con el balance.
- **Una sola lectura de FX por petición:** `FxRateHistoryPort.usdMxnRatesBetween(inicio, fin)` una vez, compartida por todos los activos. Ya cachea en `fx_rate_daily` y descarga de Banxico solo si faltan días.
- Una posición que ya está en la moneda base **nunca hace el viaje de ida y vuelta**. BIMBOA con base MXN no pasa por dólares.

### D3. Las operaciones se llevan a la base con el FX de su fecha

El costo, los flujos del TWR/MWR y `totalInvested` se convierten de la moneda de cada operación a la base con el FIX del día de la operación (`CurrencyConverter.atTradeDate`). Esto generaliza el `toBaseCurrency` actual, que solo sabía ir de MXN a USD. Una operación en la moneda base no se toca.

### D4. La presentación ya no multiplica

El historial usa el mismo patrón que `holdings-performance` (`presentComputedIn`): la respuesta ya viene en la base y solo se le adjunta el envelope `presentation`. `displayCurrency` es la base, y `fxRate` es el tipo de cambio de hoy, como dato informativo.

### D5. Los porcentajes dependen de la moneda base

[[ADR-0010]] decía que los porcentajes no cambian con la moneda. Eso solo vale si toda la serie se escala con un solo tipo de cambio. Con el FX de cada día, el TWR y el MWR en MXN incluyen la ganancia o pérdida cambiaria y **son distintos** de los de USD. Es lo correcto para quien mide en pesos, pero es un cambio de significado para el frontend (ver Action Items).

### D6. Sin tipo de cambio no se inventa nada

- Si con base MXN no hay ningún FX disponible (ni histórico ni de hoy), se calcula en USD y el envelope dice `displayCurrency: USD`. Es la regla actual de `MoneyPresentationConverter.resolve`.
- Un día sin FIX propio toma el anterior. Como `usdMxnRatesBetween` trae 10 días antes del inicio, en la práctica no quedan puntos sin tasa.

### D7. Lo que no cambia

- **La gráfica de un activo** (`/assets/{symbol}/history`) sigue en la moneda de la posición ([[ADR-0032]] D7, modo nativo).
- **El formato legado** (`Accept: application/vnd.portfolio.v1+json`) sigue en USD.
- **Las cachés por activo** (Redis y almacén) siguen en la moneda de origen. La conversión se hace después de leerlas, así que no cambian sus llaves.

## Options Considered

### Opción A: Calcular en la base desde el principio (elegida)

| Dimensión | Evaluación |
|---|---|
| Complejidad | Media: parametrizar el motor por moneda y un convertidor de series |
| Correctitud | Serie, costo, ganancia, TWR y MWR correctos en la base |
| Consistencia | Igual que `/summary` y `holdings-performance` ([[ADR-0032]] D5) |
| Costo | Una lectura de `fx_rate_daily` por petición, ya cacheada |

**Pros:** cada cifra usa el tipo de cambio que le corresponde. La gráfica cuadra con la tarjeta de balance. Las posiciones en la moneda base no se tocan.
**Cons:** el TWR y el MWR cambian de significado según la moneda, y hay que avisarle al frontend.

### Opción B: Calcular en USD y convertir cada punto con el FIX de su día al presentar

| Dimensión | Evaluación |
|---|---|
| Complejidad | Baja: solo cambia la presentación |
| Correctitud | La curva queda bien (para BIMBOA, ÷FIX(t) y ×FIX(t) se cancelan). **Las métricas no**: `totalInvested` es una suma que ya perdió el FIX de cada operación, y el TWR y el MWR quedan en dólares |
| Consistencia | La gráfica cuadraría en valor, pero el costo y la ganancia seguirían sin cuadrar con la tarjeta |

**Pros:** cambio pequeño. **Cons:** arregla la curva pero deja mal las cifras de la cabecera. Arreglarlas obliga a recalcular las operaciones en la base, que es la opción A.

### Opción C: Que el frontend convierta

Ya se rechazó en [[ADR-0010]]: cada cliente reimplementa la conversión, y el cliente no tiene el FX de cada operación.

### Opción D: Dejarlo como está (tipo de cambio de hoy)

Deja los errores de la tabla del Context. Rechazada.

## Trade-off Analysis

- **A contra B:** B es más barata y arregla lo que más se ve, la curva. Pero la cabecera de la gráfica (invertido, ganancia, TWR, MWR) seguiría contradiciendo a la tarjeta de balance, que ya calcula en la base. A cuesta un poco más y deja una sola regla de conversión en todo el dashboard.
- **Hoy con el tipo de cambio de hoy, no con el FIX de ayer:** así el último punto coincide con el balance. El costo es que el punto de hoy puede moverse un poco cuando Banxico publique el FIX del día, como ya pasa con el precio.
- **Porcentajes en la base:** se pierde la idea de un rendimiento único, pero un rendimiento en pesos que ignora el tipo de cambio engaña a quien mide en pesos.

## Consequences

**Más fácil:**
- Una sola regla de conversión en todo el dashboard: costo al FX de su fecha, valor al FX de su día, hoy al FX de hoy.
- La gráfica cuadra con el balance total, el costo y la ganancia.
- Un usuario 100 % en pesos ve sus pesos exactos, sin redondeos de ida y vuelta.

**Más difícil:**
- El TWR y el MWR dependen de la moneda base. El frontend debe dejar de suponer que son iguales en USD y MXN.
- `GetPortfolioTotalHistoryService` recibe un parámetro más, y sus pruebas cubren las dos bases.

**A revisar:**
- EUR u otras bases cuando exista otro par de FX. El convertidor se diseña por par, pero hoy solo hay USD/MXN.
- La gráfica de un activo en modo unificado (convertida a la base), si el producto lo pide ([[ADR-0032]] D5 lo define solo para Holdings).
- [[ADR-0010]]: marcar como reemplazada su regla "serie histórica v1 al spot de hoy" y la de porcentajes invariantes para series.
- **Separar el efecto cambiario de la ganancia** (pendiente desde el 2026-11-28, referencia IBKR en [[ADR-0045]]). Hoy la ganancia en MXN mezcla precio y tipo de cambio. IBKR los separa: valúa la posición al tipo de cambio del día de compra y reporta el resto como *Position/Cash FX Translation Gain/Loss*. Permitiría decir "X por el precio y Y por el dólar".

## Implementación de F1 (2026-11-28, sin commit, pendiente de compilar y probar por el dueño)

- `GetPortfolioTotalHistoryUseCase.getTotalHistory(..., baseCurrency)`. La firma de tres argumentos queda como método por defecto en USD, así que las pruebas y los usos existentes no cambian.
- `GetPortfolioTotalHistoryService`:
  - Con base MXN: la clase interna `FxToBase` hace una sola lectura de `usdMxnRatesBetween` por petición. Los días pasados usan su FIX (`floorEntry`) y hoy usa `CurrencyConverter.todayUsdMxnRate`. La convierten la cadena (USD), el almacén (`series` en la moneda del listado) y los bonos (en su moneda).
  - Las operaciones van de su moneda a la base con el FIX de su fecha (`toBaseCurrency` generalizado).
  - **Con base USD se conserva exactamente el camino anterior** (`seriesInUsd`, `accruedSeriesInUsd`).
- `PortfolioPerformancePresentationService.presentHistoryComputedIn`: declara la moneda y adjunta el envelope sin multiplicar. Si no hay tipo de cambio de hoy, el contexto cae a USD (D6).
- `PortfolioTotalHistoryController`: calcula en la base del usuario. El formato legado calcula en USD.
- Pruebas:
  - unit en base MXN: BIMBOA en pesos sin convertir más WETO en USD con el FIX de cada día (costo 920.70 y valor 1,133.70); punto de hoy con el tipo de cambio de hoy; cadena con el FIX anterior;
  - IT: CETES con base MXN en pesos exactos (costo 980.00). El tipo de cambio de hoy se fija con `@MockitoBean FxRatePort`.

**Límite conocido:** con base USD, el punto de hoy de una posición en pesos sigue convirtiéndose con el FIX más reciente, no con el tipo de cambio de hoy de la tarjeta. Es el comportamiento anterior, que se conservó a propósito.

## Action Items

### F1 — Motor en la base
1. [x] `GetPortfolioTotalHistoryUseCase`: parámetro `baseCurrency` (`USD` | `MXN`).
2. [x] Convertidor de series (`PricePoint` de una moneda a la base) con una sola lectura de `usdMxnRatesBetween` por petición; los días anteriores usan su FIX (`floorEntry`) y hoy usa `todayUsdMxnRate`.
3. [x] Series de la BMV y de bonos: con base MXN, la serie nativa (`DailyPriceHistoryStore.series`, `FixedIncomeSeriesBuilder`) sin conversión; con base USD, igual que hoy. El `accruedSeriesInUsd` de `b24cf3e` pasa a ser un caso del convertidor general.
4. [x] Operaciones: de su moneda a la base con el FIX de su fecha (`resolveRateFor` + `toBaseCurrency`, que ahora reciben la base y no convierten una operación que ya está en ella). Desde [[ADR-0045]] el efectivo de la operación (`settledCash`) se convierte con la misma tasa.
5. [x] `PortfolioTotalHistoryController`: resolver la base y presentar con el patrón de `presentComputedIn`, sin multiplicar.
6. [x] Sin ningún FX con base MXN: calcular en USD y avisarlo en el envelope (D6).

### F1 — Pruebas
7. [x] Unit del convertidor: FIX por día, fin de semana con el anterior, hoy con el tipo de cambio de hoy, sin tasas.
8. [x] Unit del servicio, base MXN:
   - GOOGL en USD: costo = USD × FIX de la compra; valor(t) = USD(t) × FIX(t);
   - BIMBOA en MXN: idéntica a su serie nativa, sin ida y vuelta;
   - el último punto coincide con el valor de `/summary`.
9. [x] Unit del servicio, base USD: sin regresión respecto a hoy.
10. [x] IT (`FixedIncomeAccrualHistoryIT`): un usuario con base MXN ve el CETES en pesos exactos, con costo de 980.00.

### F2 — Contrato
11. [x] Aviso al frontend: los campos no cambian (`meta.currency` y `presentation` ya existen). Lo que cambia es el significado: la serie y la cabecera vienen en la base calculadas con el FX de cada día, y el TWR y el MWR difieren entre USD y MXN.
    - Enviado el 2026-11-28 a la sesión de frontend "Icono BNB en Portfolio vs Transacciones". Además pide no reutilizar los porcentajes entre monedas, volver a pedir el historial al cambiar la base y no reconstruir la serie con `presentation.fxRate`. Respuesta del frontend, 2026-11-28 (revisión sin cambiar código):
      - No usa `presentation.fxRate` ni `meta.returns` del historial; las métricas salen de `/summary`.
      - Los queryKey de `portfolio-history` y `portfolio-summary` no incluyen la moneda y no se invalidan al cambiar la base: hasta 30 s se ven las cifras de la moneda anterior.
      - Un comentario de `use-total-return.ts` todavía dice que el rendimiento no depende de la moneda.
      - El balance que se calcula en el cliente usa la misma fuente de tipo de cambio que el punto de hoy, así que no hace falta alinearlo.
      - El dueño aprobó el arreglo del frontend el 2026-11-28 y ya se le pidió a esa sesión que lo implemente: la moneda en los queryKey, invalidarlos al cambiar la base y quitar el comentario.
12. [x] Actualizar [[ADR-0010]] (regla de tasa de la serie) y [[ADR-0032]] (D7 implementado para la gráfica total).

### F3 — Gráfica de un activo en la moneda base (2026-12-06, sin commit)
Pedido del frontend el 2026-12-06: el detalle de BIMBOA mostraba la gráfica en pesos (≈ 1,131 MXN) y las tarjetas en dólares (≈ 57 USD), porque `/me/portfolio/assets/{symbol}/history` devolvía la serie en la moneda del listado y sin decir cuál. Era el punto "a revisar" de este ADR. Aprobado por el dueño el mismo día.

13. [x] Convertidor compartido `BaseCurrencyFx`, extraído sin cambios de la clase interna `FxToBase` de la gráfica total: FIX de cada día, el anterior en fin de semana o festivo, hoy el tipo de cambio de hoy, y una sola lectura de `usdMxnRatesBetween` por petición. Se agrega `convertOn(monto, moneda, día)` para el precio de una operación.
14. [x] `GetAssetHoldingsHistoryUseCase.getAssetHoldingsHistory(..., baseCurrency)`. La serie conoce su moneda de origen: almacén de cierres = la del listado, cadena de proveedores = USD (D2), devengo de un bono = MXN si alguna operación fue en pesos. Se convierte a la base solo si hay regla (misma moneda o par USD/MXN). El precio de cada marcador va con el FIX del día de la operación; sin tipo de cambio queda `null`, para no mostrarlo en otra moneda. El resultado declara `currency`. La firma sin base sigue en la moneda del listado.
15. [x] Contrato, por negociación como el formato legado de `/history` (D7), pero al revés: el formato nuevo es opcional hasta que el frontend migre.
    - Sin `Accept` especial: el arreglo de siempre `[{time, value}]`, en la moneda del listado.
    - `Accept: application/vnd.portfolio.v2+json`: `{ meta: { symbol, range, currency, valueKind: "POSITION_VALUE", points, presentation }, series: [{time, value}], markers: [{time, type, quantity, price}] }`. `meta.currency` es la moneda real: la base, o la del listado si no hubo tipo de cambio para convertir.
    - Respuesta a la pregunta del frontend: la serie es el **valor de la posición** (títulos × cierre), no el precio por título; vale 0 antes de la primera compra.
    - `/assets/{symbol}/markers` no cambia: los marcadores convertidos vienen dentro del envoltorio.
16. [x] Pruebas: base USD con un listado de la BMV (FIX de cada día en la serie y en el marcador), base MXN sin conversión, llamada legada en la moneda del listado, envoltorio v2 en `PortfolioControllerIntegrationTest`. `AssetHistoryBaseCurrencyIT` (Postgres y Redis reales, FIX sembrado con dos tasas): BIMBOA con base USD en dólares con el FIX de cada día, con base MXN en pesos exactos, la moneda sigue al perfil al cambiarlo, y el arreglo legado queda en la moneda del listado. `GetPortfolioTotalHistoryServiceTest` sigue igual tras extraer el convertidor.
17. [ ] El frontend pide el envoltorio v2, etiqueta el eje con `meta.currency` y titula la gráfica "Historial de valor". Después, el envoltorio puede pasar a ser el formato por omisión.

