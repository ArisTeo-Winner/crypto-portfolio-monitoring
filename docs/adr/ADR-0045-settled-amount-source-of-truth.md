# ADR-0045: El monto liquidado del comprobante es la fuente de verdad del costo y de lo recibido

**Status:** Accepted (2026-11-29, aprobado por el dueño junto con F1–F3)
**Date:** 2026-11-28
**Deciders:** Aristeo Ortiz (dueño del producto y del backend)
**Módulos:** `transaction` (ledger, importadores, fricción), `portfolio` (motores de costo, gráfica, ganancia realizada), `statementimport` (parsers GBM y DriveWealth)
**Relacionado:** [[ADR-0003]] (fricción de corretaje; **se amplía**: el total reportado deja de usarse solo para validar), [[ADR-0011]] (splits), [[ADR-0032]] (moneda de la posición; D3 costo en la moneda de la posición), [[ADR-0044]] (gráfica en la moneda base)

## Context

### El requisito

Para replicar al centavo un estado de cuenta de GBM o IBKR:

1. Cantidad en `DECIMAL(18, 8)`.
2. Precio unitario en `DECIMAL(19, 6)` y montos liquidados (bruto, comisión, impuesto, neto) en `DECIMAL(19, 4)` o `DECIMAL(19, 2)`.
3. Guardar el precio unitario reportado **y** el monto neto liquidado del comprobante, y usar el **neto liquidado** como fuente de verdad del flujo de efectivo y del costo base.

### Lo que hay hoy (verificado en código y en la base local, 2026-11-28)

**Precisión: se cumple.**

| Columna | Tipo | Comentario |
|---|---|---|
| `transaction.quantity` | `NUMERIC(18, 8)` | Igual a lo pedido |
| `transaction.price_per_unit` | `NUMERIC(18, 8)` | Más decimales de lo pedido |
| `total_value`, `fee`, `broker_commission`, `broker_iva`, `other_fees`, `realized_pnl` | `NUMERIC(18, 8)` | Admiten hasta ~9,999 millones por operación, suficiente para un portafolio personal |
| `dividend_detail.tax_withheld` | `NUMERIC(18, 8)` | La retención de dividendos |

**Fuente de verdad: no se cumple.**

- El neto del comprobante **no se guarda**:
  - `GbmEquityImportService` y `DriveWealthImportService` leen `netAmount`;
  - `GbmFrictionCalculator` solo lo compara con el neto calculado: si la diferencia pasa de 0.05 marca `REQUIERE_REVISION`;
  - después el neto se descarta.
- `total_value` se guarda como `cantidad × precio` sin redondear (`TransactionService.calculateGrossAmount`).
- Al editar una operación, `total_value` se recalcula con cantidad × precio.
- En GBM-BMV la comisión se **recalcula** desde la tasa: 0.25 % truncada, más IVA del 16 % sobre la comisión sin truncar (regla de [[ADR-0003]]). No se lee del comprobante.
- En DriveWealth la comisión sale del comprobante, pero el bruto guardado es cantidad × precio y no el `principalAmount` reportado.
- Una operación `REQUIERE_REVISION` entra al costo igual que las demás: la marca avisa, pero no corrige.

**La regla del costo está repetida en seis lugares, y no todos parten del mismo dato:**

| Consumidor | Costo de una compra | Lo recibido en una venta |
|---|---|---|
| `PortfolioService` (acumulado de `portfolio_entry`) | `total_value + fee` | costo promedio |
| `RealizedPnLService` (portfolio) | `precio × cantidad + fee` | `precio × cantidad − fee` |
| `RealizedGainsQueryService` (para el módulo `tax`) | `precio × cantidad (+ fee)` | `precio × cantidad − fee` |
| `TransactionRealizedPnlService` (transaction, persiste `realized_pnl`) | `total_value` (o precio × cantidad si es 0) + fee | ídem |
| `GetPortfolioTotalHistoryService` (gráfica) | `total_value` y `fee` convertidos a la base | ídem |
| `TransactionService.getTransactionDetails` (pantalla de detalle) | `total_value + fee` | `total_value − fee` |

**Ejemplo real (WETO, alta manual):**

| | Cifra |
|---|---|
| Comprobante: total de la compra | 41.48 USD + 0.10 USD de comisión |
| Guardado: `total_value` | 41.4845728 (377.13248 × 0.11) |
| Diferencia | 0.0046 USD: dentro de la tolerancia, así que no queda ninguna marca |

Una operación así no se nota. Muchas operaciones fraccionarias, o comisiones recalculadas que se separan del comprobante hasta 5 centavos cada una, alejan el costo base, la ganancia realizada y la gráfica del estado de cuenta, y nada lo registra.

### Referencia: cómo reporta Interactive Brokers (revisado el 2026-11-28)

Fuentes:
- las notas del webinar *TWS Statements* (PDF que entregó el dueño);
- la muestra de *Trade Confirmation Report* de IBKR (captura del dueño: compra de futuros ESU7 del 26-jul-2017).

**Estado de cuenta:**
- **La comisión entra en el costo y en lo recibido en la venta** con el método FIFO, tanto para la ganancia realizada como para la no realizada. En la vista MTM va en columna aparte.
- **La ganancia realizada se calcula por FIFO**, emparejando cada cierre con las aperturas más antiguas. El costo de las posiciones abiertas se muestra por lote.
- Operaciones, comisiones, costo y ganancia en otra moneda se convierten **al tipo de cambio del día de la operación**. El efecto cambiario va en líneas aparte (*Position/Cash FX Translation Gain/Loss*).
- Saldos a **fecha de operación** y a **fecha de liquidación**.
- Las correcciones de precio (*Price Adjustments*) se registran como la operación original **más** la ajustada, no como una edición.

**Confirmación de operación (muestra de futuros):**

| Columna | Ejemplo | Formato |
|---|---|---|
| Trade Date/Time | 2017-07-26, 16:05:15 | Fecha y hora |
| Settle Date | 2017-07-27 | Fecha de liquidación (T+1) |
| Price | 2,474.7500 | 4 decimales |
| Notional Value | −123,737.50 | 2 decimales; **negativo en compra** |
| Comm / Fee | −2.04 / 0.00 | 2 decimales; cargos en negativo |
| Multiplier (sección de instrumento) | 50 | Notional = cantidad × precio × multiplicador |
| Conid | 236950077 | Identificador del contrato en IBKR |

- Cada **orden** agrupa sus **ejecuciones** (una por bolsa y hora), con un total por símbolo.
- En futuros el notional **no es efectivo que sale**: solo se pagan la comisión y la ganancia o pérdida diaria. La muestra no trae columna de neto.
- La confirmación de acciones trae otras columnas (lo recibido o pagado y el neto) que esta muestra no enseña. Hace falta un ejemplo de acciones antes de escribir un importador de IBKR.

## Decision

### D1. Guardar lo que dice el comprobante

Columnas nuevas en `transaction`:

| Columna | Tipo | Significado |
|---|---|---|
| `settled_amount` | `NUMERIC(19, 4)` | Monto neto liquidado, siempre positivo, en la moneda de la operación. En una compra es lo que salió de la cuenta (bruto + comisiones + impuestos); en una venta, lo que entró (bruto − comisiones − impuestos). |
| `reported_gross_amount` | `NUMERIC(19, 4)` | El bruto o principal del comprobante, si lo trae |
| `settled_amount_source` | `VARCHAR(20)` | `BROKER_DOCUMENT` (importado de un comprobante), `USER_ENTERED` (lo capturó el usuario) o `null` (no hay dato) |
| `settlement_date` | `DATE` | Fecha de liquidación del comprobante (D8), si la trae |

Los importadores guardan los montos en **valor absoluto**. El signo (IBKR reporta la compra y la comisión en negativo) solo sirve para leer el comprobante; el sentido lo da el tipo BUY/SELL.

Las columnas actuales (`NUMERIC(18, 8)`) no se migran: ya cumplen la precisión.

### D2. Una sola regla, dueña del ledger

La regla vive en el dominio de `transaction` (`Transaction.settledCash()`), porque ese módulo es dueño del ledger:

- **Con `settled_amount`:** el costo de la compra o lo recibido en la venta **es** `settled_amount`.
- **Sin él:** el camino de hoy. En una compra, `total_value + fee`; en una venta, `total_value − fee`.

`portfolio` no recalcula la regla. `PortfolioTransactionSnapshot` trae un campo nuevo `settledCash`, ya resuelto y nunca nulo, y los seis consumidores lo usan en lugar de armar el costo con precio, cantidad y comisión.

### D3. Los motores reciben efectivo, no precio

`AcbEngine` y `FifoEngine` agregan `buyWithCost(quantity, totalCost)` y `sellWithProceeds(quantity, netProceeds)`. El precio unitario queda como dato informativo y para valuar.

Beneficio adicional: con un split, el costo total no cambia. Solo se ajusta la cantidad, sin dividir el precio entre el factor ([[ADR-0011]]).

### D4. La comisión mostrada cuadra con el comprobante

Cuando hay `settled_amount`:

- Se guarda `fee = |settled_amount − bruto|`, donde el bruto es `reported_gross_amount` o, si no viene, `total_value`. Así `bruto ± fee = settled_amount` exacto.
- El desglose `broker_commission + broker_iva + other_fees` sigue siendo el del comprobante o el recalculado.
- Si la suma del desglose no da `fee`, la diferencia de redondeo va a una columna nueva `settlement_adjustment` (`NUMERIC(19, 4)`). El invariante de [[ADR-0003]] pasa a ser `commission + iva + other_fees + settlement_adjustment = fee`.

### D5. `REQUIERE_REVISION` cambia de significado

Antes significaba "el costo puede estar mal". Ahora el costo sale del comprobante; la marca solo dice que nuestro modelo de comisión no reproduce al del broker por más de la tolerancia. Sirve para detectar cambios de tarifa, no para corregir el costo.

### D6. Edición

- Si la edición no toca cantidad, precio ni comisión, `settled_amount` se conserva.
- Si los toca y el request trae `settledAmount`, se usa el nuevo.
- Si los toca y no lo trae, `settled_amount` queda vacío y la operación vuelve al camino derivado. Un monto del comprobante que ya no corresponde a la operación no se conserva.

### D7. Alcance

- **F1–F2:** BUY y SELL de acciones, ETF y cripto.
- **F3:** DIVIDEND (neto recibido después de retención) y REDEEM (bonos), con la misma regla.
- **Fuera de alcance:**
  - **Las reglas fiscales.** El módulo `tax` recibe el mismo costo porque el costo base tiene que ser uno solo, pero no cambia ninguna regla de ISR ni de retención.
  - **Los derivados** (futuros, opciones). La regla "el monto liquidado es el costo" solo vale para instrumentos que se pagan completos. En un futuro el notional (cantidad × precio × multiplicador) no sale de la cuenta, y en una opción el precio se multiplica por 100. El sistema no los maneja hoy. Si entran, necesitan su propio modelo: multiplicador, margen y liquidación diaria.

### D8. Fecha de liquidación

- `settlement_date` se guarda cuando el comprobante la trae (GBM, DriveWealth, IBKR).
- Hace pareja con `settled_amount`: el monto dice cuánto se liquidó, la fecha dice cuándo.
- Los cálculos siguen usando la **fecha de operación**, como IBKR en sus saldos a fecha de operación. La de liquidación es informativa hasta que exista un modelo de efectivo con saldos a fecha de liquidación.

### D9. Ejecuciones e idempotencia del importador

- Una orden puede llegar en varias ejecuciones (IBKR: un renglón por bolsa y hora).
- Regla: **una transacción por ejecución**, nunca la orden agregada. Así el costo por lote del FIFO coincide con el del broker, y una orden parcial no se confunde con una completa.
- La llave de idempotencia de cada ejecución es:
  - el identificador de ejecución del broker, cuando lo trae;
  - si no lo trae, la combinación (broker, cuenta, símbolo, fecha-hora, cantidad, precio, bolsa).
- Reimportar el mismo comprobante, entero o en partes, no duplica ni pierde ejecuciones.
- Los identificadores del broker (Conid de IBKR) se guardan como identificador externo junto al FIGI de [[ADR-0040]], cuando exista un importador de IBKR.

### D10. FIFO para cuadrar con el broker

- IBKR calcula la ganancia realizada por FIFO. Con costo promedio el número no cuadra aunque el costo sea exacto.
- `FifoEngine` ya existe, y el módulo `tax` elige entre `AVERAGE_COST` y `FIFO`. F2 lleva esa misma elección a la vista de ganancia realizada del usuario.
- El valor por defecto de esa vista se decide al implementar F2. El del módulo `tax` no se toca (los temas fiscales siguen pospuestos).

## Options Considered

### A. Guardar el neto liquidado + una sola regla en el ledger + motores por efectivo (elegida)

| Dimensión | Evaluación |
|---|---|
| Complejidad | Media: una migración, un campo en el snapshot, seis consumidores y dos motores |
| Exactitud | Al centavo del comprobante cuando existe; igual que hoy cuando no |
| Riesgo de regresión | Bajo: las operaciones existentes no tienen `settled_amount` y siguen el camino actual |
| Mantenimiento | Mejora: la regla del costo deja de estar repetida en seis lugares |

**Pros:** cumple el requisito; elimina la diferencia entre motores (unos usan `precio × cantidad`, otros `total_value`); el split ya no toca el costo.
**Contras:** cambia la firma de los motores y del snapshot; requiere aviso al frontend para el campo opcional del alta manual.

### B. Solo cuadrar al guardar (`fee := neto − bruto`), sin tocar consumidores

| Dimensión | Evaluación |
|---|---|
| Complejidad | Baja |
| Exactitud | Incompleta: `RealizedPnLService` y `RealizedGainsQueryService` usan `precio × cantidad` y seguirían con 41.4845728 |
| Mantenimiento | Igual que hoy |

**Contras:** no arregla los motores; la diferencia de redondeo se esconde dentro de la comisión; una edición vuelve a recalcular `total_value`.

### C. Bajar la tolerancia a 0.01 y no cambiar nada más

**Contras:** solo marca más operaciones; el costo sigue sin salir del comprobante.

### D. Redondear `total_value` a 2 decimales al guardar

**Contras:** es una heurística: cada broker redondea distinto (GBM trunca la comisión, DriveWealth reporta el principal); un redondeo a centavos no garantiza dar el monto del comprobante.

## Trade-off Analysis

- **A contra B:** B es más barato, pero deja dos de los seis consumidores con otro número. El costo es lo que más se lee en el sistema (gráfica, ganancia, ISR); tener dos versiones es peor que el costo de una refactorización acotada.
- **Precisión `(18, 8)` contra `(19, 4)`:** solo las columnas nuevas usan `(19, 4)`. Migrar las existentes no mejora la exactitud y obliga a reescribir una tabla grande.
- **Regla en `transaction` contra regla en `shared`:** el ledger es dueño del dato; `portfolio` recibe el resultado en el snapshot y la regla no sale del módulo que la conoce. Se evita otro tipo en `shared`.

## Consequences

**Más fácil:**
- El costo, la ganancia realizada y la gráfica cuadran con el estado de cuenta cuando hay comprobante.
- Una sola regla de costo; un cambio futuro (otro broker, otro cargo) se hace en un lugar.
- Los splits no tocan el costo.

**Más difícil:**
- Las importaciones tienen que mapear bien el neto y el bruto de cada formato de comprobante.
- El frontend debe ofrecer el campo opcional "Total liquidado" en el alta y la edición manual.

**A revisar:**
- Las operaciones ya importadas no tienen `settled_amount`. Una reimportación del mismo comprobante hoy se descarta por idempotencia; F3 propone que, al encontrar la duplicada, llene `settled_amount` si está vacío.
- Si el formato de estado de cuenta GBM (`GBM_STATEMENT`) trae el neto por renglón; verificarlo en F1.
- `portfolio_entry.total_invested` (`NUMERIC(18, 2)`) es un acumulado de apoyo: pasa a sumar `settledCash`.
- **Separar el efecto cambiario** de la ganancia, como hace IBKR con *FX Translation Gain/Loss*: queda como pendiente de [[ADR-0044]], no de este ADR.
- **Correcciones sin edición:** IBKR registra un ajuste de precio como la operación original más la ajustada. Hoy la D6 borra el neto al editar. Pasar a un ledger que solo crece (reverso + operación nueva) sería otro ADR.
- **Importador de IBKR:** necesita un ejemplo real de confirmación de acciones (lo pagado o recibido y el neto) antes de diseñarse.

## Action Items

> **Estado 2026-11-29:** F1, F2 y F3 implementadas, sin commit. El dueño compila y corre las
> pruebas. Pendientes marcados abajo.

### F1 — Dato y regla
1. [x] Migración `V2026_11_29_01__transaction_settled_amount.sql`: `settled_amount`,
   `reported_gross_amount` y `settlement_adjustment` (`NUMERIC(19, 4)`), `settled_amount_source`
   (`VARCHAR(20)` con `CHECK`) y `settlement_date` (`DATE`). Además, el neto no es negativo y no
   puede existir sin origen. Las operaciones existentes quedan en `null`.
2. [x] `Transaction.settledCash()` y `settledCash(retención)` con la regla de D2. Registros viejos
   con `total_value` en 0 siguen usando cantidad × precio. Pruebas en `TransactionSettledCashTest`.
3. Importadores:
   - [x] `GbmEquityImportService` y `DriveWealthImportService` guardan el `netAmount` como
     `settled_amount` (`BROKER_DOCUMENT`); DriveWealth guarda su Principal Amount como
     `reported_gross_amount`. Montos en valor absoluto.
   - [x] `settlement_date`: DriveWealth la lee de la columna Settle Date de su renglón. El
     comprobante de GBM no trae fecha de liquidación.
   - [ ] **`GBM_STATEMENT` sin verificar:** el parser solo lee emisora, títulos, precio y comisión
     de cada renglón. Hace falta ver en un estado real si el renglón trae el neto antes de
     guardarlo. Mientras tanto esas operaciones siguen el camino derivado.
   - [x] Una transacción por ejecución: cada comprobante de GBM y de DriveWealth ya es una sola
     ejecución. **Las llaves de idempotencia existentes no se cambiaron**: cambiarlas haría que
     reimportar un comprobante ya registrado lo duplicara. La llave por identificador de ejecución
     de D9 aplica a importadores nuevos (IBKR).
4. [x] Fricción (D4) en `Transaction.applySettlement`: `fee = |settled − bruto|`; el residuo va a
   `settlement_adjustment`; `ReviewStatus` documentado con el significado de D5. En dividendos el
   neto no reescribe la comisión.
   - **Refinamiento 2026-11-29 (bruto del comprobante):** sin bruto reportado, el bruto es
     `total_value` si ya está en centavos exactos (BMV: precio a centavos × títulos enteros). Con
     fracciones de centavo (títulos fraccionarios) y con desglose, se deduce del neto: `neto − cargos`
     en una compra y `neto + cargos` en una venta. Se guarda en `reported_gross_amount`. Así WETO
     queda como su comprobante: 41.48 + 0.10 = 41.58, sin ajuste. Antes quedaba 41.4845728 de bruto,
     0.0954272 de comisión total y un ajuste de −0.0046. El ajuste solo aparece cuando el bruto es
     conocido (reportado o en centavos exactos) y los cargos no cuadran.
   - Las respuestas escriben los decimales sin notación científica
     (`spring.jackson.generator.write-bigdecimal-as-plain=true`): un cero sale `0.00000000`, no
     `0E-8`.
5. [x] Alta y edición manual: `settledAmount` opcional (`USER_ENTERED`) en compra, venta, edición y
   dividendo; regla de edición de D6 en `applySettlementOnUpdate`; una operación importada tampoco
   permite cambiar su neto.

### F2 — Consumidores
6. [x] `PortfolioTransactionSnapshot.settledCash`, llenado por `TransactionHistoryAdapter` con la
   retención del dividendo. `PortfolioAccountingTransaction.settledCash` lo lleva a los motores.
7. [x] `AcbEngine` y `FifoEngine`: `buyWithCost` y `sellWithProceeds`. El lote FIFO guarda su costo
   total y prorratea exacto al venderse en parte.
8. [x] Los seis consumidores usan `settledCash`: `PortfolioService` (posición y rendimiento),
   `RealizedPnLService`, `RealizedGainsQueryService`, `TransactionRealizedPnlService`,
   `GetPortfolioTotalHistoryService` (convertido a la base según [[ADR-0044]], y el MWR) y
   `getTransactionDetails`. También `GetAssetHoldingsHistoryService` y `UserDividendQueryService`.
9. Pruebas:
   - [x] caso WETO (41.58 con neto, 41.5845728 sin neto), GBM con y sin residuo, DriveWealth con
     principal y fecha, venta, dividendo, edición que borra el neto (`TransactionSettledCashTest`);
   - [x] FIFO contra costo promedio con dos compras a distinto precio y split sin cambio de costo
     (`SettledCashEnginesTest`);
   - [ ] GBM-BMV con un comprobante PDF real de punta a punta.
10. [ ] IT de punta a punta: importar un comprobante y comparar costo, ganancia y último punto de la
    gráfica contra el documento.
11. [x] Aviso al frontend enviado el 2026-11-29 (campo "Total liquidado", `netAmount` y campos nuevos
    del detalle, selector de método).
12. [x] `GET /me/portfolio/equity/realized?method=AVERAGE_COST|FIFO`. **Valor por defecto:
    `AVERAGE_COST`**, para que nada cambie sin que el usuario lo pida.

### F3 — Dividendos, bonos y reimportación
13. [x] DIVIDEND (neto después de retención) y REDEEM con la misma regla. Hoy ningún flujo crea
    REDEEM; la regla queda lista para cuando exista.
14. [x] La reimportación de un comprobante GBM o DriveWealth ya registrado llena `settled_amount` y
    `settlement_date` cuando están vacíos, sin duplicar la operación, y recalcula posición y
    ganancia.

### Cambios de comportamiento que conviene saber
- **FIFO incluye la comisión de la compra en el costo del lote** (antes la omitía). Aplica a la
  vista nueva y al módulo `tax` cuando pide FIFO, como manda D7: un solo costo base.
- **El neto del detalle de un dividendo descuenta la retención** (antes solo restaba `fee`).
