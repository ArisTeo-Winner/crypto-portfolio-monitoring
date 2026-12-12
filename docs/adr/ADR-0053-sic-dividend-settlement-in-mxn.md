# ADR-0053: Liquidación de dividendos de emisoras extranjeras del SIC en pesos

- **Estado:** Aceptado (2026-12-11)
- **Fecha:** 2026-12-10
- **Deciders:** Aristeo Ortiz (dueño de producto y arquitectura)
- **Módulos afectados:** `transaction` (accrual, derecho por listado, conversión, estados del dividendo), `portfolio` (registro incremental de la posición), `statementimport` (fase posterior), `marketdata` (solo lectura del FIX)
- **Relacionados:** ADR-0014 (acciones corporativas), ADR-0024 (accrual automático al comprar), ADR-0029 (Mis Dividendos), ADR-0031 (perfil fiscal del dividendo), ADR-0032 (moneda de la posición), ADR-0040 (identidad del valor y del listado), ADR-0044 (moneda base), ADR-0045 (monto liquidado), ADR-0046 (resumen del día), ADR-0047 (sello de tasas), ADR-0052 (portafolios)

> La numeración `0051` puede estar ocupada en el repositorio del frontend, que comparte la serie desde ADR-0052; por eso este es `0053`.

---

## 1. Contexto

### 1.1 Cómo se paga en la realidad

Una emisora extranjera listada en el SIC (Sistema Internacional de Cotizaciones), por ejemplo `NVDA *`, declara su dividendo en dólares en su mercado de origen (XNAS). El tenedor mexicano que la compró en pesos en la BMV (XMEX) **no recibe dólares**:

1. El custodio (Indeval) cobra el dividendo en USD en el extranjero.
2. Se retiene el impuesto de origen (EUA 10 % con W-8BEN) y el ISR mexicano (10 % sobre el neto). Este es el perfil `FOREIGN_VIA_LOCAL_CUSTODY` del ADR-0031.
3. El neto se convierte a pesos con el tipo de cambio del día de pago.
4. **El monto en MXN se deposita en efectivo en el saldo disponible del contrato** (GBM, u otra casa de bolsa: la regla depende del listado, no del broker). No se reinvierte ni cambia la cantidad de títulos.

### 1.2 Qué hace hoy el sistema

`DividendAccrualService.accrue()` registra el dividendo **con la moneda y la bolsa del evento corporativo** (USD, XNAS). No usa las del lote del tenedor. Consecuencias, verificadas en la base local el 2026-12-10:

| Hecho | Evidencia |
|---|---|
| La compra es de 2 NVDA en **XMEX/MXN** a 3,307, con fecha de operación 2025-11-21 | `transaction` BUY |
| Se acreditaron 5 dividendos en **USD/XNAS**: ex-dates 2025-12-04, 2026-03-11, 2026-06-04, 2026-09-10 y 2026-12-02 | `dividend_detail`, origen `ACCRUED` |
| La retención ya es la cadena SIC: 0.02 bruto → 0.0038 retenido (10 % + 10 % sobre neto) | `tax_withheld`, `TREATY_W8BEN`, 0.10/0.10 |
| El registro incremental buscó la posición NVDA **en USD**, no la encontró y **creó una posición fantasma con cantidad 0** | `portfolio_entry` c11d4aed…, el único caso en la base |
| Uno de los dividendos tiene fecha de pago 2026-12-23, en el futuro | ex-date 2026-12-02 |
| Afectado hoy: **solo NVDA**, 5 dividendos | consulta sobre dividendos `ACCRUED` en USD de tenedores con compra XMEX/MXN |

Además:
- **El derecho se calcula por `(usuario, portafolio)`.** Si un mismo portafolio tuviera NVDA en XNAS (IBKR, USD) y en XMEX (GBM, MXN), se acreditaría un solo dividendo por la suma y en una sola moneda.
- **Un dividendo con fecha de pago futura no se puede convertir a pesos:** el FIX de ese día todavía no existe.
- **La reconciliación completa** documenta la suposición contraria: *"los de un valor del SIC llegan en dólares"*.
- **`transaction.portfolio_entry_id` es `NOT NULL`:** todo dividendo necesita una posición a la cual apuntar, aunque el tenedor la haya vendido completa entre la ex-date y el pago.

### 1.3 Lo que se pide

Que el registro del dividendo refleje lo que el usuario ve en su estado de cuenta de GBM: **pesos, en efectivo, el día de pago, asociados a su posición en el SIC**. Sin posiciones fantasma y sin mezclar monedas.

---

## 2. Requisitos

**Funcionales**
- **RF1.** Un dividendo de una emisora extranjera tenida vía SIC (lote en XMEX) se registra en **MXN**.
- **RF2.** Se asocia a la posición del tenedor en ese listado. **Un dividendo nunca crea una posición.**
- **RF3.** El derecho se fija en la ex-date. El cobro ocurre en la fecha de pago. Antes del pago, el dividendo es **por cobrar**, no ingreso.
- **RF4.** El monto en MXN es una **estimación** (FIX del día de pago) hasta que llegue el comprobante del broker. El comprobante manda (ADR-0045).
- **RF5.** Se conserva el dato declarado (USD por acción, bruto y retención en USD) para auditoría y para el módulo fiscal.
- **RF6.** El efectivo no altera la cantidad ni el costo de la posición (no hay reinversión automática).

**No funcionales**
- **Idempotencia.** Una llave por `(usuario, portafolio, listado, símbolo, ex-date)`. Volver a correr el accrual no duplica nada.
- **Inmutabilidad** de lo ya liquidado: la conversión de un dividendo `PAID` no se recalcula si cambia el FIX después (ADR-0047).
- **Volumen bajo:** decenas de dividendos por usuario al año. No hay presión de rendimiento; la prioridad es la exactitud contable.
- **Sin lógica fiscal nueva:** las tasas y perfiles siguen en ADR-0031/0047.

---

## 3. Decisión

### D1. La liquidación sigue al lote del tenedor, no al evento corporativo

Se separan dos hechos:

- **El evento** (marketdata): el emisor declara X USD por acción en su mercado de origen.
- **El cobro** (transaction): lo que recibe *este* tenedor según *el listado donde tiene sus títulos*.

Un resolutor puro en el dominio, `DividendSettlementProfile.of(eventMarket, holderListing)`, decide moneda de liquidación, mercado del registro y perfil fiscal:

| Mercado del evento | Listado del lote | Caso | Moneda de liquidación | Perfil fiscal (ADR-0031) |
|---|---|---|---|---|
| EUA (XNAS, XNYS…) | XMEX | **Extranjera vía SIC** | **MXN** | `FOREIGN_VIA_LOCAL_CUSTODY` |
| EUA | XNAS, XNYS… | Bróker en EUA | USD | Según ADR-0031 |
| MX (XMEX) | XMEX | Emisora nacional | MXN | Según ADR-0031 |

La detección del SIC **no necesita un catálogo de domicilios ni saber el broker**. Basta con que el evento venga de un mercado distinto de MX y el lote esté en XMEX. Si la regla no aplica a una combinación desconocida, se usa la moneda del evento y se emite un WARN, como hoy.

### D2. Derecho por listado

`DividendEntitlementCalculator.HolderScope` pasa de `(userId, portfolioId)` a **`(userId, portfolioId, mic)`**. El `mic` normalizado viene de `ListingMarkets` y, si el lote no lo tiene, de la moneda (ADR-0032).

Cada listado genera su propio dividendo, con su moneda. La llave de idempotencia incluye el `mic`.

### D3. Dos capas en el registro: lo declarado y lo liquidado

El dividendo se guarda en la moneda de liquidación (`currency = MXN`, `mic = XMEX`), con el desglose que lo explica. Columnas nuevas en `dividend_detail`, mediante una **migración nueva**:

| Columna | Ejemplo NVDA, pago 2026-10-01 |
|---|---|
| `declared_currency` | USD |
| `declared_gross` | 0.50 (2 × 0.25) |
| `declared_withheld` | 0.095 |
| `fx_rate` | FIX USD/MXN del día de pago |
| `fx_rate_date` | 2026-10-01 |
| `fx_source` | `BANXICO_FIX_ESTIMATE` o `BROKER_DOCUMENT` |

`transaction.total_value` y `tax_withheld` quedan en MXN, cada uno igual a su monto declarado × FIX, redondeado a centavos por renglón (así redondea el comprobante).

**Orden del cálculo:** primero se aplica la retención en USD (cadena ADR-0031), después se convierte. Así se replica lo que hace el custodio y no se pierde el dato fiscal en moneda de origen.

Cuando se importa el comprobante de GBM, su neto en MXN va a `settled_amount` con `BROKER_DOCUMENT` (ADR-0045), y `fx_source` cambia a `BROKER_DOCUMENT`. La estimación nunca escribe `settled_amount`: ese campo solo guarda lo que dice un documento o el usuario.

### D4. Un dividendo nunca crea una posición

**Esta es la defensa, independiente de D1.** En `PortfolioService.applyTransaction`, un `DIVIDEND`:

1. se asocia a la posición de `(portafolio, símbolo, mic)` del lote;
2. si no existe en esa moneda, a la posición abierta del mismo portafolio y símbolo;
3. si no hay ninguna (el tenedor vendió todo entre la ex-date y el pago, y aun así cobra), se asocia a la última posición conocida del listado. La reconciliación conserva esa fila mientras tenga dividendos, marcada como cerrada.

   > *Alternativa a decidir en F1:* permitir `portfolio_entry_id` nulo **solo** para `DIVIDEND` (con un `CHECK`). Es más limpio en el modelo, pero toca consultas que hoy asumen el vínculo.

El efecto sobre la posición es nulo: la cantidad, el costo y el promedio no cambian (RF6). El ingreso se suma al rendimiento total (ADR-0014), en la moneda de la posición.

### D5. Ciclo de vida: anunciado → pagado

`dividend_detail.status`:

```
           ex-date ≤ hoy, pago > hoy                 fecha de pago ≤ hoy y existe el FIX
evento ──────────────────────────────► ANNOUNCED ─────────────────────────────────► PAID
   │                                   (por cobrar:                                (ingreso; conversión
   │  pago ≤ hoy al acreditar           sin monto MXN                               fija e inmutable)
   └──────────────────────────────────────────────────────────────────────────────►    │
                                                                 comprobante GBM        ▼
                                                                 ──────────────► PAID + settled_amount
                                                                                 (BROKER_DOCUMENT)
```

- **`ANNOUNCED`:** guarda el derecho (cantidad, DPS, bruto declarado) pero **no cuenta como ingreso** en `/me/dividends`, en el resumen del día (ADR-0046) ni en el rendimiento total. Se muestra como "próximo pago".
- **Paso a `PAID`:** un job diario (zona America/Mexico_City, después de la publicación del FIX) convierte con el FIX del día de pago y publica `DividendSettledEvent` por el outbox de Modulith. Si el FIX de ese día no está, reintenta al día siguiente, sin inventar tasa.
- **El caso NVDA 2026-12-23** queda `ANNOUNCED` hasta esa fecha.

### D6. Efectivo

"En efectivo, al saldo disponible" se modela como **el propio dividendo `PAID`**: es el evento de caja.

La app hoy no lleva saldo de efectivo (ADR-0046). `DividendSettledEvent` deja listo el punto de enganche para un futuro libro de efectivo por portafolio y moneda, sin construirlo ahora.

### D7. Fiscal: sin cambios

La cadena de retención del SIC ya se aplica bien (los datos lo confirman). Este ADR **solo entrega al resolutor de ADR-0031 el listado del lote**, para que elija el perfil por tenedor y no por evento. Las tasas, el CFDI y el ISR anual siguen en ADR-0031/0047/0017.

### D8. Corrección de los datos existentes

Afecta hoy a **un usuario, un símbolo (NVDA), 5 dividendos y 1 posición fantasma**. Se corrige **reacreditando**, no con SQL a mano:

1. Un endpoint de administrador, por usuario, borra los dividendos `ACCRUED` afectados mediante `DividendReconciliationService` (que ya olvida las llaves de idempotencia).
2. Vuelve a correr el accrual con la regla nueva.
3. Reconcilia el portafolio, lo que elimina la fila con cantidad 0.

Esto modifica datos del usuario, así que **se ejecuta solo con su confirmación explícita**. Los dividendos `MANUAL` o de comprobante nunca se tocan.

---

## 4. Diseño

### 4.1 Flujo

```
marketdata                         transaction                                         portfolio
──────────                         ───────────                                         ─────────
DividendDetectedEvent ───────► DividendAccrualService.accrue(evento)
(USD, XNAS, DPS, ex, pago)        │
                                  ├─ EntitlementCalculator ─► {(user, portf, mic) → cantidad}   (D2)
                                  │
                                  ├─ por cada tenedor:
                                  │    SettlementProfile.of(XNAS, XMEX) = SIC / MXN             (D1)
                                  │    retención en USD (ADR-0031, perfil por tenedor)          (D7)
                                  │    pago > hoy ? ANNOUNCED : convertir con FIX → PAID         (D3, D5)
                                  │
                                  └─ registerDividendTransaction(MXN, XMEX) ─────► applyTransaction
                                                                                   └─ DIVIDEND: posición
                                                                                      existente, nunca crea (D4)
DividendSettlementJob (diario) ─► ANNOUNCED con pago ≤ hoy y FIX disponible → PAID
                                  └─ outbox: DividendSettledEvent ─► (futuro libro de efectivo)
GBM statement import (F4) ─────► settled_amount BROKER_DOCUMENT, fx_source = BROKER_DOCUMENT
```

El FIX se lee del puerto existente `marketdata.application.port.out.FxRateHistoryPort`, en el `@NamedInterface` que ya expone marketdata. No se crea otro proveedor.

### 4.2 Contrato de lectura (ADR-0029)

`GET /me/dividends` agrega, sin romper el contrato:

- `status`: `ANNOUNCED` | `PAID`;
- `settlementCurrency`;
- `declared`: `{ currency, perShare, gross, withheld }`;
- `fx`: `{ rate, date, source }`.

Los montos principales siguen en la moneda base del perfil (ADR-0044) y, por defecto, solo suman los `PAID`. El frontend puede mostrar "Pagado en MXN · declarado 0.25 USD por acción · FIX 18.xx (estimado)".

---

## 5. Opciones consideradas

### A. Arreglo mínimo: el dividendo en USD se asocia a la posición en MXN

| Dimensión | Evaluación |
|---|---|
| Complejidad | Baja |
| Exactitud contable | **Mala:** el ingreso queda en USD, cuando GBM depositó pesos |
| Conciliación con el broker | Imposible sin convertir a mano |

Quita la posición fantasma, pero deja el ingreso en una moneda que el usuario nunca recibió y mezcla monedas dentro de una posición en MXN. **Se adopta solo como la defensa D4, no como solución.**

### B. Liquidación por listado del tenedor, estimada con FIX y corregida con el comprobante (**recomendada**)

| Dimensión | Evaluación |
|---|---|
| Complejidad | Media: resolutor puro, 6 columnas, un estado y un job diario |
| Exactitud | Alta: coincide con el estado de cuenta, salvo la diferencia entre el FIX y el tipo de cambio del custodio, que corrige el comprobante |
| Encaje | Reutiliza ADR-0031 (perfil), ADR-0040 (listado), ADR-0045 (comprobante), ADR-0047 (inmutabilidad) y el outbox |

### C. No acreditar automáticamente en el SIC; esperar al comprobante

| Dimensión | Evaluación |
|---|---|
| Complejidad | Baja en accrual, alta en importación |
| Experiencia | Mala: sin importar el estado de cuenta, el usuario no ve ningún dividendo. Además, la importación de GBM hoy no lee dividendos |

Descartada. El comprobante se integra como corrección en B (F4), no como única fuente.

---

## 6. Consecuencias

- **Más fácil:**
  - `/me/dividends` y el rendimiento total cuadran con el estado de cuenta de GBM.
  - Desaparecen las posiciones fantasma.
  - El mismo símbolo en dos listados ya no se mezcla.
  - Los dividendos futuros dejan de contar como ingreso.
- **Más difícil:**
  - Se agrega un estado y un job diario.
  - Hay una diferencia pequeña entre la estimación (FIX) y la tasa real del custodio, hasta que llega el comprobante.
  - El caso "vendió todo antes del pago" exige decidir entre fila cerrada y vínculo nulo (D4).
- **A revisar después:**
  - Londres y otros mercados del SIC (GBX→GBP→MXN) cuando llegue ADR-0040 F4b.
  - Dividendos en especie y opcionales (scrip).
  - Un libro de efectivo por portafolio que consuma `DividendSettledEvent`.
  - Un dividendo con DPS de 0.25 en 2026 para NVDA, distinto del histórico de 0.01: verificar contra el proveedor antes de la reacreditación.

---

## 7. Plan por fases

| Fase | Contenido | Pruebas |
|---|---|---|
| **F0** | D4: `DIVIDEND` nunca crea posición, en las rutas por portafolio y por usuario. Corrige el comentario de la reconciliación | Unit `PortfolioService`; IT: BUY NVDA XMEX/MXN y luego un dividendo USD deja **una** posición con cantidad 2 y ninguna fila con cantidad 0 |
| **F1** | D1 + D2 + D3: resolutor, `HolderScope` con `mic`, columnas declaradas/FX (migración nueva), conversión con FIX del día de pago | Unit del resolutor (3 casos de la tabla D1); unit del accrual SIC con FIX fijo (redondeo por renglón); IT con NVDA en XMEX y XNAS en el mismo portafolio: dos dividendos, cada uno en su moneda |
| **F2** | D5: `ANNOUNCED`/`PAID`, job diario, `DividendSettledEvent`, `/me/dividends` filtra y expone `status` | IT: pago futuro queda `ANNOUNCED` y sin ingreso; al avanzar el reloj y con FIX disponible pasa a `PAID`; sin FIX se reintenta |
| **F3** | D8: reacreditación por usuario (endpoint de admin) | IT del backfill; **se ejecuta sobre datos reales solo con confirmación** |
| **F4** | statementimport: renglón de dividendo del estado de cuenta GBM → `settled_amount` `BROKER_DOCUMENT` | Con el PDF de muestra de `src/test/resources/statementimport/` |

F0 es independiente y corrige el síntoma ya reportado por el frontend. Puede ir en su propio commit antes del resto.

## 8. Acciones

1. [ ] Aprobación del dueño de este ADR. Decidir en D4 entre fila cerrada y `portfolio_entry_id` nulo solo para `DIVIDEND`.
2. [ ] F0 (fix acotado), con su prueba de regresión.
3. [ ] F1–F2.
4. [ ] Confirmación del usuario para F3 sobre sus 5 dividendos NVDA y la posición fantasma.
5. [ ] Avisar al frontend del contrato nuevo de `/me/dividends` (campos aditivos).
6. [ ] F4 cuando se tenga un estado de cuenta GBM real con un renglón de dividendo del SIC.
