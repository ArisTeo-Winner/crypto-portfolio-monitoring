# ADR-0050: Límites de dominio y alcance de la terminología: el Terminology Service no es un cajón de sastre

**Status:** Accepted (2026-12-04). F1 implementada sin commit.
**Date:** 2026-12-04
**Deciders:** Aristeo Ortiz (dueño del producto y del backend)
**Módulos afectados:** `terminology` (alcance y gobierno), `asset`, `marketdata`, `transaction`, `portfolio`, `tax`, `ratebook`, `statementimport`, `user` (solo se nombran como dueños; no cambian)
**Relacionado:** [[ADR-0049]] (Terminology Service), [[ADR-0047]] D0 (un esquema por módulo, sin llaves foráneas entre esquemas), [[ADR-0040]] (identidad del valor: FIGI + MIC + moneda), [[ADR-0014]] (corporate actions), [[ADR-0039]] (auditoría), [[ADR-0045]] (monto y fecha de liquidación), [[ADR-0042]]/[[ADR-0043]] (calendario)

> La numeración se comparte con el frontend. El 0050 está libre en los dos repositorios (verificado el 2026-12-04).

## Context

### El riesgo

El ADR-0049 creó el servicio de terminología para que cada cifra tenga un solo nombre. Ahora aparecen otros dominios institucionales: Reference Data, Corporate Actions y SEC Filings, más los 8 de la arquitectura *front-to-back*: Market Data, OMS/EMS, Clearing & Settlement, IBOR/ABOR, Taxation & Cost Basis, Performance, Reconciliation & Audit, y Compliance/KYC.

Todos tienen vocabulario propio: `Adjusted Close`, `Partial Fill`, `DVP`, `Tax Lot`, `Wash Sale`, `Break`, `Margin Call`. La tentación es meter en `terminology` todo lo que "sea un término". Así el módulo acabaría guardando también los datos de esos dominios:

- listas de bolsas, monedas o tipos de evento;
- eventos corporativos concretos;
- textos de reportes regulatorios;
- reglas de negocio disfrazadas de "definición".

Eso es un cajón de sastre. Un módulo que sabe de todo, del que todos dependen, y que nadie puede cambiar sin romper a otro.

### Lo que ya existe

| Dominio institucional | Dueño hoy (módulo) | Hechos que posee | ADR |
|---|---|---|---|
| Financial Terminology | `terminology` | Conceptos `fin.*`, etiquetas, definiciones, prohibidos | 0049 |
| Reference Data | `asset` (+ calendario en `marketdata`) | Catálogo, `security_listing`, FIGI, MIC, estado de cotización, festivos | 0040, 0041, 0042, 0043 |
| Corporate Actions | `marketdata` (evento) + `transaction` (efecto por usuario) | `corporate_action` y sus detalles, ciclo de vida | 0011, 0014, 0015 |
| SEC Filings | **nadie** (no existe) | — | — |
| Market Data & Pricing | `marketdata` + `portfolio` (`daily_price_bar`) | Cotizaciones, FX, cierres diarios | 0021–0023, 0033–0036 |
| OMS / EMS | **fuera de alcance**: la app no envía órdenes | Solo la ejecución registrada (`transaction`) | 0045 D9 |
| Clearing & Settlement | `transaction` + `ratebook` | Monto y fecha de liquidación, comisiones | 0003, 0045, 0047 |
| Position Keeping (IBOR/ABOR) | `portfolio` (+ efectivo, ADR-0030) | Posiciones, lotes, saldo | 0030, 0032 |
| Taxation & Cost Basis | `tax` + motores de `portfolio` + `ratebook` | ISR por régimen, ACB/FIFO, tasas con vigencia | 0005, 0017, 0031, 0047 |
| Portfolio Analytics & Performance | `portfolio` | TWR/MWR, resumen del día, gráfica en moneda base | 0044, 0046 |
| Reconciliation & Audit | `statementimport` + `user` (auditoría) + idempotencia en `transaction` | Importación, bitácora inmutable | 0039 |
| Compliance, Risk & KYC/AML | `user` + `shared` (límites de peticiones) | Sesiones, permisos, auditoría de acceso | 0037, 0038 |

Conclusión: casi todos los dominios ya tienen dueño. Falta una regla escrita que diga qué entra en `terminology` y qué no.

## Decision

### D1. La terminología es lenguaje, no hechos: prueba de pertenencia

`terminology` es un **esquema de conceptos** al estilo W3C SKOS. Cada concepto tiene un ID estable, una etiqueta preferida, etiquetas cortas, una definición, términos prohibidos y relaciones de "no es lo mismo que". El módulo sirve un *published language* (DDD): cómo se le dice a cada concepto en pantalla. No dice qué existe ni qué pasó.

Un dato entra en `terminology` solo si responde **sí a las tres preguntas**:

1. ¿Es el **nombre o la definición** de una idea, y no una instancia (un valor, un emisor, un evento, un documento)?
2. ¿Cambia **solo porque decidimos renombrarlo o redefinirlo**, y no porque cambió el mercado, el usuario o un proveedor?
3. ¿Se puede mostrar **sin consultar ningún otro módulo**?

| Ejemplo | ¿Terminología? | Dueño |
|---|---|---|
| "Ganancia no realizada" / definición / prohibir "ganancia histórica" | Sí | `terminology` |
| "Split" como etiqueta de un tipo de evento | Sí (concepto `fin.corporateAction.split`) | `terminology` |
| El split 20:1 de GOOGL del 2022-07-15 | No: es un hecho | `marketdata` |
| La lista de MIC (XNYS, XMEX, XLON) o de monedas ISO 4217 | No: es reference data | `asset` |
| Que BMV cierra el 2026-12-12 | No: es reference data | `marketdata` (calendario) |
| La tasa de IVA del 16 % o la retención del 10 % | No: es una regla con vigencia | `ratebook` |
| El método de cálculo de "costo abierto" | Solo la **descripción** legible (`computation`); el cálculo vive en `portfolio` | `portfolio` |
| Un 10-K, su texto o sus cifras XBRL | No: es un documento externo | futuro `filings` |
| Etiquetas `us-gaap:Revenues` o el código ISO 20022 `SPLF` | No como copia; solo como **correspondencia** (D5) | `terminology` guarda la correspondencia |

### D2. Cada espacio de nombres tiene un dueño de significado

El segundo segmento del ID es el espacio de nombres: `fin.<espacio>.<nombre>`. Cada espacio pertenece a **un** contexto acotado. Ese dueño decide qué significa el concepto y responde por `computation.sourceFields`. `terminology` solo decide cómo se dice.

| Espacio | Dueño de significado | Conceptos de hoy |
|---|---|---|
| `pnl`, `return`, `invested` | `portfolio` (Performance) | `fin.pnl.*`, `fin.return.total`, `fin.invested.cumulative` |
| `costBasis`, `method` | `portfolio` (Cost Basis); `tax` solo consume | `fin.costBasis.open`, `fin.method.*` |
| `income` | `transaction` (dividendos y staking recibidos) | `fin.income.*` |
| `corporateAction` | `marketdata` | `fin.corporateAction.split` |
| `fixedIncome` | `asset` (clase de activo) | `fin.fixedIncome.government` |
| `portfolio`, `cryptoWallet` | `portfolio` | `fin.portfolio`, `fin.cryptoWallet` (retirable) |
| `shares` | `asset` | `fin.shares` |

Reglas:

- El espacio es siempre el segundo segmento del ID. Los IDs de un solo segmento (`fin.portfolio`, `fin.shares`) son su propio espacio. Los IDs no se renombran nunca (ADR-0049).
- El registro vive en `terminology.concept_namespace`. La columna `concept.namespace` se deriva del ID y tiene llave foránea al registro, así que la base rechaza un concepto sin dueño (F1).
- Un espacio nuevo se agrega con una enmienda a este ADR, que nombra a su dueño. No se crea un espacio por pantalla.
- `TermDomain` (`portfolio`, `transactions`, `reporting`) **no es** el espacio de nombres. `TermDomain` es la familia de pantallas que pide el paquete. El espacio es quién define el significado. Son dos ejes distintos y no se fusionan. Tampoco se agrega un `TermDomain` por cada dominio institucional: se agrega cuando una familia de pantallas lo necesita.

### D3. Las listas de códigos son del dueño; la terminología solo pone nombre

Los enums y catálogos (tipo de transacción, tipo de corporate action, clase de activo, fase del mercado) **se quedan en su módulo**. `terminology` no los copia ni los valida.

Para mostrar un código, su dueño publica la correspondencia código → concepto. Por ejemplo, `CorporateActionType.SPLIT → fin.corporateAction.split`. Una prueba del módulo dueño comprueba que cada concepto mapeado exista, no esté retirado y sea de un espacio de ese dueño.

**Enmienda 2026-12-05 (F2, decisión del dueño):** la prueba lee el artefacto publicado `docs/contracts/terminology/terminology-concepts.v1.json`, no `terminology.api`. El artefacto ya está verificado contra la base por `TerminologySchemaFitnessIT`, así que la garantía es la misma, la prueba es unitaria y el dueño no depende de `terminology` en producción. `terminology.api` se crea cuando aparezca un consumidor en ejecución (correos, PDF, CSV; ADR-0049 D1). Un valor del enum sin concepto devuelve vacío: todavía no tiene nombre gobernado.

Así, un código nuevo en `marketdata` no obliga a tocar `terminology` hasta que se quiera mostrar. Cuando se quiera mostrar, la prueba falla y avisa.

### D4. Ningún hecho entra al esquema `terminology`: función de aptitud

Dos pruebas automáticas lo hacen cumplir:

1. **Lista blanca de columnas del esquema `terminology`.** Una prueba de migración recorre `information_schema.columns` del esquema `terminology` y falla si aparece una columna fuera de la lista aprobada, o un nombre de dato de instancia (`symbol`, `isin`, `figi`, `mic`, `price`, `amount`, `quantity`, `ex_date`, `user_id`, `filing_*`). Agregar una columna exige cambiar la lista en el mismo PR, y esa línea del diff es la que se revisa.
2. **Independencia del módulo.** `terminology` no depende de ningún otro módulo de negocio. Ya lo garantizan Modulith y ArchUnit; se agrega una regla explícita en `architecture/terminology`. La dirección es una sola: los dueños pueden depender de `terminology.api`, y nunca al revés.

**Enmienda 2026-12-04 (C1, acordada con el frontend y aprobada por el dueño):** la correspondencia código → concepto tiene **una sola fuente**, el enum del dueño, y viaja en su DTO:

- El enum expone `conceptId()`, por ejemplo `CorporateActionType.SPLIT.conceptId() = "fin.corporateAction.split"`.
- El DTO del dueño lo serializa junto al código con la convención `<campo>ConceptId`, por ejemplo `{"type": "SPLIT", "typeConceptId": "fin.corporateAction.split"}`. Es un campo aditivo y solo existe para códigos que se muestran.
- El frontend no mantiene mapas propios: muestra `t(typeConceptId)`. Así el hecho y su nombre viajan juntos.
- Se descartó publicar la correspondencia desde terminología (`/code-mappings`), porque obligaría a `terminology` a conocer las listas de códigos de otros módulos (D1).

### D5. Los estándares externos se enlazan, no se copian

Cada estándar tiene su lugar:

| Estándar | Qué es | Dónde vive |
|---|---|---|
| ISO 10383 (MIC), ISO 4217, ISO 3166, ISO 6166 (ISIN), OpenFIGI, ISO 10962 (CFI) | Listas de códigos e identificadores | `asset` (reference data) |
| ISO 15022 / 20022 CAEV (`SPLF`, `DVCA`, `MRGR`…) | Tipo de evento corporativo | `marketdata`, como atributo de `corporate_action` |
| XBRL US-GAAP / IFRS, EDGAR | Taxonomía y documentos de reportes | futuro `filings` |
| FIX (OrdType, TimeInForce, ExecType) | Mensajería de órdenes | fuera de alcance (no hay OMS) |
| EDM Council FIBO | Ontología de conceptos financieros | referencia semántica de `terminology` |
| W3C SKOS | Modelo de un esquema de conceptos | forma del modelo de `terminology` |

`terminology` guarda solo **correspondencias** SKOS entre sus conceptos y los de un esquema externo: una tabla `concept_mapping(concept_id, scheme, code, match)` con `match ∈ {exact, close, broad, narrow}`. Por ejemplo, `fin.corporateAction.split ↔ ISO20022:SPLF (exact)` y `fin.pnl.realized ↔ FIBO:…RealizedGain (close)`. No se importan FIBO ni XBRL completos. Solo se enlaza lo que mostramos.

### D6. Los demás dominios se quedan donde están; lo nuevo nace como módulo propio

- **Reference Data:** `asset` sigue siendo el maestro de valores (ADR-0040). El calendario sigue en `marketdata` (ADR-0042/43). No se crea un módulo `referencedata` para renombrar lo que ya funciona.
- **Corporate Actions:** el evento sigue en `marketdata` y el efecto por usuario en `transaction` (ADR-0014). No se mueven.
- **SEC Filings:** cuando haya un requisito real, nace como módulo `filings` con esquema propio (ADR-0047 D0), puerto de proveedor (EDGAR u otro) y su `*CredentialsIT`. Publica eventos; no escribe en otros esquemas. Sus conceptos de pantalla (`fin.filing.*`) son de su dueño, y `terminology` solo los nombra.
- **Fuera de alcance, explícito:** OMS/EMS (no enviamos órdenes), contabilidad de partida doble/ABOR (no somos libro auditado) y KYC/AML (no somos custodio). Si aparecen sus términos en pantalla (por ejemplo "ejecución parcial" en un comprobante importado), se nombran como conceptos de quien los muestra, sin crear el dominio.

### D7. Escala por límite de módulo, no por tamaño de la terminología

- Cada contexto acotado es un módulo Modulith con esquema propio y eventos por outbox (ADR-0047 D0, ADR-0039). Si un día se extrae un servicio, se extrae por ese límite, y `terminology` sigue siendo un servicio de solo lectura con caché (ADR-0049 D5).
- **Presupuesto del paquete:** un paquete de un `TermDomain` no debe pasar de 300 conceptos ni de 100 KB comprimido. El backend lo vigila en `TerminologyApiIT` y el `terminology:snapshot` del frontend falla con las mismas cifras (C3). Si se acerca, la salida es partir por familia de pantallas, nunca meter lógica en el servicio. Una prueba sobre el catálogo sembrado vigila el presupuesto.
- **Gobierno:** el PO firma la etiqueta, y el dueño del espacio firma el significado y el `computation`. Las dos firmas viven en la migración revisada en PR (ADR-0049 D2). Un PR que agrega conceptos a un espacio debe tener la revisión del dueño.

## Consequences

**Positivas**

- `terminology` se queda chico y estable. Solo cambia cuando cambia el lenguaje.
- Cada pregunta tiene un solo dueño. "¿Qué significa?" lo responde el dueño del espacio. "¿Cómo se dice?", `terminology`. "¿Qué pasó?", el módulo del hecho.
- Las pruebas de D4 detectan el deslizamiento en el PR, no meses después.
- Los estándares (ISO, FIBO, XBRL) entran sin copiar sus catálogos ni atarnos a sus versiones.

**Negativas / costos**

- Mostrar un código nuevo pide dos pasos: el código en su módulo y el concepto en `terminology` (D3). Es deliberado.
- Hace falta mantener el registro de espacios y la lista blanca de columnas.
- `terminology.api` deja de ser opcional en cuanto haya un consumidor en ejecución; la prueba de D3 usa el artefacto publicado (enmienda F2).

**Riesgos**

- Que alguien guarde un hecho dentro de `definition` como texto (por ejemplo "IVA del 16 %"). Mitigación: revisión del PR y una regla de términos prohibidos para cifras con vigencia. Las definiciones no llevan tasas ni fechas.

## Plan por fases

| Fase | Contenido | Código |
|---|---|---|
| F0 | Este ADR. Registro de espacios en la tabla de D2 | Ninguno |
| F1 ✅ | `V2026_12_04_01__terminology_namespace_registry.sql`: `concept_namespace` sembrada con D2, `concept.namespace` generada + FK, dueños limitados a módulos existentes. `TerminologySchemaFitnessIT`: lista blanca de columnas, marcadores de dato de instancia, registro = D2, FK. ArchUnit: dependencia de un solo sentido, `terminology` solo conoce `shared`. Presupuesto en `TerminologyApiIT` (300 conceptos, 100 KB gzip por idioma y dominio) | `terminology`, tests |
| F1b ✅ | Enmiendas del 2026-12-04 con el frontend: texto plano (CHECK `<`/`>`, `V2026_12_04_02`), 400 `TERMINOLOGY_INVALID_CONCEPT_ID`, 500 `TERMINOLOGY_INTERNAL_ERROR`, `terminology-concepts.v1.json` y `SHA256SUMS` con sus pruebas (ver ADR-0049 D4/D6) | `terminology`, contrato |
| F2 ✅ | `CorporateActionType.conceptId()` (`Optional`; hoy solo `SPLIT → fin.corporateAction.split`, en `draft`). `CorporateActionTypeConceptTest` contra el artefacto publicado. Regla ArchUnit en `marketdata`: todo DTO o clase de `inbound` con un campo `CorporateActionType` lleva `<campo>ConceptId` (String). Hoy ninguna respuesta expone el tipo, así que no hay DTO que cambiar. `terminology.api` se pospone hasta tener un consumidor en ejecución (enmienda de D3) | `marketdata`, tests |
| F2b | Conceptos para `DIVIDEND`, `MERGER`, `TENDER_OFFER`, `DELISTING`, `BANKRUPTCY` y `SPINOFF`, y aprobación del PO de `fin.corporateAction.split`, cuando una pantalla los muestre | `terminology` (migración), `marketdata` |
| F3 | `concept_mapping` SKOS (D5) y campo opcional `mappings` en `GET /concepts/{id}` (cambio aditivo, versión menor) | `terminology`, contrato OpenAPI |
| F4 | Módulo `filings`, solo cuando exista un requisito de producto | nuevo módulo |

Las migraciones ya creadas (V2026_12_03_01/02) no se editan. F1 es una migración nueva.
