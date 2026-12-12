# ADR-0054: Clasificación del tipo de dividendo por evento y perfil de dividendos por activo

**Status:** Accepted (2026-12-11)
**Date:** 2026-12-10
**Deciders:** Aristeo Ortiz (dueño de producto y arquitectura)
**Módulos afectados:** `marketdata` (ingesta, clasificación, perfil del activo), `transaction` (ruteo del accrual por forma de pago), `terminology` (conceptos, solo correspondencia)
**Relacionados:** ADR-0011 (splits), ADR-0014 (acciones corporativas), ADR-0024 (accrual automático), ADR-0029 (Mis Dividendos, columna Tipo pendiente), ADR-0031 (perfil fiscal), ADR-0049/0050 (terminología y dueño de enums), ADR-0053 (liquidación SIC en MXN)

## Context

"¿Qué tipo de dividendo ofrece este activo?" tiene **dos ejes independientes**, y hoy el sistema los mezcla o los pierde:

| Eje | Pregunta | Valores reales |
|---|---|---|
| **Forma de pago** | ¿Qué recibe el tenedor? | Efectivo, acciones, a elección (efectivo o acciones), reembolso de capital |
| **Recurrencia** | ¿Es parte de su política o es extraordinario? | Recurrente (con frecuencia: trimestral, mensual…), especial, suplementario, irregular |

### Qué entregan los proveedores (verificado el 2026-12-10)

- **Massive `/stocks/v1/dividends`:**
  - Es explícitamente un registro de dividendos **en efectivo**.
  - Trae `distribution_type` con 5 valores (`recurring`, `special`, `supplemental`, `irregular`, `unknown`) y `frequency` (0 = no recurrente; 4 = trimestral; 12 = mensual…).
  - NVDA: 0.25 USD por acción, `recurring`, `frequency=4`, último pago 2026-12-23 (antes 0.01; el aumento es real según el proveedor).
- **Massive `/v3/reference/dividends`** (endpoint anterior, estilo Polygon): trae `dividend_type` con `CD` (ordinario), `SC` (especial), `LT`/`ST` (ganancia de capital de fondos). **También es solo efectivo**: su "tipo" es la recurrencia, no la forma de pago. El backend usa `/stocks/v1/dividends`, que da las mismas fechas y montos y una recurrencia más fina (5 valores contra 2). Si alguna vez se usa este endpoint, la traducción es `CD` → `RECURRING`, `SC` → `SPECIAL`, y `LT`/`ST` quedan como formas pendientes para ETFs. No se pudo consultar en vivo desde el conector de Massive de esta sesión (no está en su lista permitida).
- **Massive `/stocks/v1/splits`:** trae `adjustment_type` (`forward_split`, `reverse_split`, `stock_dividend`).
  - NVDA 2021-07-20 4:1 viene como `stock_dividend`.
  - Ya se aplica como ajuste de cantidad (ADR-0011), correctamente sin ingreso.
- **DataBursatil `/v2/emisoras`:** cada pago del `historico` trae un campo `tipo`, por ejemplo `"DIVIDENDO EN EFECTIVO"` (8 casos en fixtures). **Hoy se ignora**: el adaptador fija `distributionType = "recurring"` para todo.
- **FMP, EODHD y AlphaVantage:** solo efectivo; la recurrencia sale de `frequency` cuando la hay.

### Qué hace hoy el código

1. `DividendSyncService.resolveDistributionType` colapsa los 5 valores de Massive en 2: `special` → `SPECIAL` y **todo lo demás → `RECURRING`**. Un suplementario o irregular se cuenta como recurrente y contamina el crecimiento del dividendo.
2. **La forma de pago no existe en marketdata.** El adaptador de DataBursatil reutiliza la columna de recurrencia para decir "efectivo".
3. `DividendDetectedEvent(symbol, ex, pago, dps, currency)` no lleva forma, recurrencia ni frecuencia. Por eso:
   - el accrual registra **siempre** `"CASH"`;
   - la columna *Tipo* de `/me/dividends` quedó pendiente (ADR-0029 v2).
4. `AssetDividendStatusEntity` sabe si el activo **paga o no** (`PAYS`/`NONE`/`UNKNOWN`), pero no **cómo** paga.

### Riesgo de no hacerlo

En la BMV son comunes los dividendos **en acciones** y los **reembolsos de capital**. Con la regla actual, un dividendo en acciones de DataBursatil se acreditaría como **efectivo**: ingreso inventado en el rendimiento y en Mis Dividendos.

## Decision

Clasificar cada evento en **dos ejes canónicos al ingerirlo** (en marketdata, dueño de los hechos de mercado según ADR-0050). Sobre esa clasificación se deriva un **perfil de dividendos por activo**. El accrual solo genera efectivo cuando la forma es efectivo.

### D1. Dos enums canónicos en `marketdata.domain.model`

```java
enum DividendPaymentForm {
  CASH, STOCK, ELECTIVE, RETURN_OF_CAPITAL, UNKNOWN
}

enum DividendRecurrence {
  RECURRING, SPECIAL, SUPPLEMENTAL, IRREGULAR, UNKNOWN
}
```

- `DividendRecurrence` reemplaza a `DividendDistributionType`; se migran los valores existentes.
- Cada valor publica su `conceptId()` de terminología (por ejemplo `fin.dividend.paymentForm.cash`), con el mismo molde que `CorporateActionType` en ADR-0050 F2. Los conceptos nacen en `DRAFT`.

### D2. Traducción por proveedor, explícita y con el valor original guardado

| Proveedor | Forma | Recurrencia |
|---|---|---|
| Massive dividends | `CASH` (el endpoint es solo efectivo) | Los 5 valores 1:1 |
| Massive splits, `stock_dividend` | `STOCK`, **solo informativo**: la cantidad ya la ajusta ADR-0011; nunca genera accrual | `IRREGULAR` |
| DataBursatil `tipo` | `…EFECTIVO` → `CASH`; `…ACCIONES` → `STOCK`; `REEMBOLSO…` → `RETURN_OF_CAPITAL`; `…ELECCION…`/`…OPCIONAL…` → `ELECTIVE`; **otro → `UNKNOWN` + WARN** | Inferida de la serie de pagos (D4); `UNKNOWN` si no alcanza |
| FMP / EODHD / AlphaVantage | `CASH` | `frequency > 0` → `RECURRING`; `0` → `IRREGULAR`; sin dato → `UNKNOWN` |

Reglas:
- **Se guarda el texto original** (`provider_raw_type`) para auditoría y para ampliar la tabla sin adivinar.
- **Nunca se infiere `CASH` de un texto desconocido.** Solo los endpoints que son por definición de efectivo dan `CASH` sin texto.
- Los valores de `tipo` de DataBursatil distintos de `"DIVIDENDO EN EFECTIVO"` **no están verificados** con datos reales. La tabla se confirma con una llamada real en `DataBursatilCredentialsIT` antes de F1.

### D3. El evento cruza los módulos con la clasificación

`DividendDetectedEvent` agrega `paymentForm`, `recurrence`, `frequency` y `exchange`. El último lo necesita ADR-0053, que hoy lo obtiene por otra vía.

Son campos aditivos; un consumidor viejo los ignora.

### D4. Perfil de dividendos por activo: lo que el activo *ofrece*

Es una vista derivada de los eventos de los últimos 3 años, más los anunciados:

```json
GET /api/v1/market/dividends/NVDA/profile

{
  "symbol": "NVDA",
  "pays": true,
  "paymentForms": ["CASH"],
  "policy": { "recurrence": "RECURRING", "frequency": 4, "frequencyLabel": "QUARTERLY" },
  "currency": "USD",
  "lastAmountPerShare": 0.25,
  "trailing12mPerShare": 0.76,
  "hasSpecials": false,
  "nextPayment": { "exDate": "2026-12-02", "payDate": "2026-12-23", "amountPerShare": 0.25 },
  "stockDistributions": [{ "date": "2021-07-20", "ratio": "4:1", "kind": "STOCK" }],
  "asOf": "2026-12-10",
  "sources": ["massive"]
}
```

Reglas del perfil:
- `pays` sale del estado existente (`AssetDividendStatusEntity`).
- `paymentForms` reúne las formas vistas en los eventos de **efectivo y acciones distribuidos como dividendo**. Un split puro no cuenta.
- `policy` es la recurrencia y frecuencia **dominantes** de los recurrentes de los últimos 24 meses. Si hay menos de 2 pagos, la recurrencia es `UNKNOWN` (no se adivina con un solo pago).
- **Se calcula al leer** y se cachea en Redis 24 h, con invalidación al sincronizar. Con unas decenas de eventos por símbolo no amerita una tabla.
- Es **público**, igual que `/market/dividends/{sym}/growth`, con el mismo limitador. La moneda es la **declarada**: lo que recibe un tenedor del SIC en MXN lo define ADR-0053 por tenedor, no el perfil.

### D5. El accrual se rutea por forma de pago

| Forma | Acción en `transaction` |
|---|---|
| `CASH` | Accrual normal de efectivo (ADR-0024 + ADR-0053), con `dividend_detail.dividend_type = CASH` |
| `STOCK` desde splits | Nada: ADR-0011 ya ajusta la cantidad |
| `STOCK` desde el feed de dividendos (BMV) | **No se acredita.** Va a una cola de revisión del admin, porque el costo y el tratamiento fiscal son de ADR-0031/0017 |
| `RETURN_OF_CAPITAL` | **No es ingreso.** Va a revisión: reduce el costo, y el ajuste lo define el módulo fiscal |
| `ELECTIVE`, `UNKNOWN` | Revisión. Nunca se acredita como efectivo por omisión |

La "cola de revisión" es el estado `NEEDS_REVIEW` en `corporate_action` (ya tiene `CorporateActionStatus`), más un listado admin. No se construye un flujo nuevo.

### D6. Consumidores que cambian

- **`/me/dividends` (ADR-0029 v2):** expone `paymentForm`, `recurrence` y `frequencyLabel`. Cierra la columna *Tipo* pendiente.
- **Crecimiento del dividendo:** usa solo `RECURRING` (hoy excluye solo `SPECIAL`, así que cuenta suplementarios e irregulares).
- **`dividend_detail.dividend_type`** de `transaction` (`CASH`/`STOCK`, ya existente) se llena desde el evento, no fijo.

## Options Considered

### Option A: Pasar el texto del proveedor tal cual

| Dimension | Assessment |
|---|---|
| Complexity | Baja |
| Cost | Nulo |
| Scalability | Mala: cada proveedor tiene su vocabulario (`recurring`, `DIVIDENDO EN EFECTIVO`…) |
| Team familiarity | Alta |

**Pros:** sin migración ni enums.
**Cons:** el frontend y el accrual tendrían que entender a cada proveedor; no se puede decidir "¿es efectivo?" de forma confiable; rompe ADR-0050 (enums en su módulo dueño).

### Option B: Clasificación canónica en dos ejes al ingerir + perfil derivado (**recomendada**)

| Dimension | Assessment |
|---|---|
| Complexity | Media: 2 enums, una tabla de traducción por adaptador, 3 columnas, un endpoint de lectura |
| Cost | Sin llamadas extra: los datos ya llegan en las respuestas actuales |
| Scalability | Un proveedor nuevo solo agrega su fila de traducción |
| Team familiarity | Alta: mismo molde que `CorporateActionType` y que los adaptadores actuales |

**Pros:** una sola verdad para accrual, UI y fiscal; protege contra efectivo inventado; cierra ADR-0029 v2.
**Cons:** la tabla de DataBursatil depende de valores aún no verificados (por eso `UNKNOWN` + revisión); hay que migrar `distribution_type`.

### Option C: Clasificación manual por activo, capturada por el admin

| Dimension | Assessment |
|---|---|
| Complexity | Baja en código, alta en operación |
| Cost | Trabajo manual por cada emisora |
| Scalability | Mala |
| Team familiarity | Alta |

**Pros:** control total.
**Cons:** no escala; además el tipo es **por evento**, no por activo (una emisora que paga efectivo puede decretar un dividendo en acciones). **Se adopta solo como corrección** de eventos `UNKNOWN`/`NEEDS_REVIEW`, no como fuente.

## Trade-off Analysis

La decisión central es **dónde vive la verdad**: en el evento, no en el activo. El "tipo que ofrece el activo" (D4) es una conclusión estadística sobre sus eventos y puede cambiar. El tipo de *un pago* es un hecho y es lo que mueve dinero.

Por eso B clasifica cada evento y deriva el perfil, en vez de guardar una etiqueta por emisora (C).

La segunda decisión es **ante la duda, no acreditar efectivo**. Un `UNKNOWN` que espera revisión cuesta una notificación al admin. Un dividendo en acciones acreditado como efectivo cuesta un ingreso falso en el rendimiento y en el reporte fiscal del usuario.

## Consequences

- **Más fácil:**
  - mostrar "NVDA: efectivo, trimestral, 0.25 USD por acción, próximo pago 23-dic";
  - la columna *Tipo* en Mis Dividendos;
  - un crecimiento del dividendo sin extraordinarios;
  - agregar proveedores.
- **Más difícil:**
  - mantener la tabla de traducción de DataBursatil;
  - atender la cola de revisión (se espera que sea rara: casos de la BMV).
- **A revisar después:**
  - el tratamiento de `STOCK` (BMV) y `RETURN_OF_CAPITAL` en costo e ISR, fuera de aquí (ADR-0031/0017, fiscal aparte);
  - las distribuciones de ETFs y FIBRAs (ganancia de capital, resultado fiscal), que pueden requerir formas adicionales;
  - si el perfil se vuelve consultado en masa (pantallas de búsqueda), pasar de calcular al leer a una proyección persistida.

## Action Items

1. [ ] Aprobación de este ADR.
2. [ ] **F1 Clasificación:** enums con `conceptId`; traducción en los adaptadores (Massive 5 valores, DataBursatil `tipo`, FMP/EODHD por `frequency`); migración **nueva** con `payment_form`, `provider_raw_type` y migración de `distribution_type` a `recurrence`; `DividendDetectedEvent` extendido. Antes, verificar los valores reales de `tipo` con `mvn test "-Dtest=*CredentialsIT"`.
3. [ ] **F2 Perfil:** `GET /api/v1/market/dividends/{symbol}/profile`, con caché, público y con limitador. Pruebas: NVDA (efectivo trimestral) y una emisora sin dividendos (`pays=false`); `UNKNOWN` con un solo pago.
4. [ ] **F3 Ruteo del accrual:** solo `CASH` acredita; lo demás va a `NEEDS_REVIEW`. IT: un evento `STOCK` de DataBursatil **no** crea transacción.
5. [ ] **F4 Contrato:** campos aditivos en `/me/dividends` y crecimiento solo con `RECURRING`; avisar al frontend.
6. [ ] **F5 Corrección del admin** de eventos en revisión. Molde: endpoints admin de ADR-0015/0043.
7. [ ] Coordinar con ADR-0053: el mismo `DividendDetectedEvent` extendido sirve a los dos; implementar D3 una sola vez.
