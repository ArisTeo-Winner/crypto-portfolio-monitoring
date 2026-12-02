# ADR-0047: Tarifario oficial: tasas de comisión, IVA e impuestos publicadas por un administrador, con vigencia

**Status:** Accepted (2026-11-29, aprobado por el dueño; F0, F1 y F2 implementadas, sin commit). Rev. 1, 2026-11-29: tarifas reales de GBM, Bursanet, IBKR y Bitso; reglas fiscales anuales y con condiciones; escalón calculado; almacenamiento y caché. Rev. 2, 2026-11-29: fronteras de módulo con D0, solo eventos y puertos y un esquema por módulo. Rev. 3, 2026-11-29: eventos importantes por el outbox de Spring Modulith, listos para publicarse en Kafka o RabbitMQ)
**Date:** 2026-11-29
**Deciders:** Aristeo Ortiz (dueño del producto y del backend)
**Módulo:** nuevo módulo `ratebook` (dueño de los datos de referencia); consumidores: `transaction` (fricción, dividendos), `tax`
**Relacionado:** [[ADR-0003]] (fricción GBM), [[ADR-0005]] (desglose manual y validación del IVA), [[ADR-0017]] (ISR por régimen), [[ADR-0030]] (efectivo), [[ADR-0031]] (retención de dividendos), [[ADR-0040]] F5 (jurisdicción por bolsa), [[ADR-0043]] (molde: publicación oficial por administrador), [[ADR-0039]] (auditoría durable), [[ADR-0045]] (los montos del comprobante mandan)

## Context

### La pregunta

¿Por qué canal carga un administrador las tasas que usa el sistema, y dónde se guardan? Por ejemplo:

- comisiones por broker y plan: GBM, Bursanet/Actinver, IBKR, Bitso, DriveWealth…;
- el IVA de las operaciones en México;
- la retención de dividendos;
- el ISR.

### Cómo están hoy (verificado 2026-11-29)

| Tasa | Dónde vive | Problema |
|---|---|---|
| Comisión GBM 0.25 %, IVA 16 %, tolerancia 0.05 | `application.properties` → `GbmFrictionProperties` (`friction.gbm.*`, con variables de entorno) | Una sola tasa para todos; sin vigencia; cambiarla exige redeploy |
| Respaldo de las mismas | `FrictionRates.standard()` y `@DefaultValue` en código | Valores en código |
| Tope del IVA manual (16 %) | `ManualIvaPolicy.MAX_IVA_RATE`, en código | No sigue a la configuración |
| Retención de dividendos | `DividendTaxProperties` (`dividend.tax.*`) | Sin vigencia; supone siempre el 10 % con tratado (W-8BEN) |
| ISR cedular | `tax.cedular-rate.*` (comentadas en `application.properties`) | Sin vigencia: un cambio de tasa reescribiría el cálculo de años anteriores |
| Otros brokers | No existen | Solo GBM tiene modelo de comisión |

**Lo que sí está bien:** cada operación guarda sus **montos** (comisión, IVA, otros, neto), no su tasa. Desde [[ADR-0045]] el costo sale del neto del comprobante. Cambiar una tasa no reescribe operaciones pasadas.

**Error que hay hoy:** al importar un comprobante de GBM, el sistema recalcula la comisión **siempre al 0.25 %**. Un usuario en un escalón más bajo ve un desglose falso y la operación queda `REQUIERE_REVISION` sin razón. El costo no se afecta porque sale del neto. El comprobante imprime la tasa cobrada ("Comisión 0.25% $3.87"); ver la F0.

### Tarifas reales revisadas (2026-11-29)

| Broker | Fuente | Cálculo | Escalón según | Escalones | Mínimo y máximo por orden | Otros |
|---|---|---|---|---|---|---|
| **GBM** | gbm.com/faqs (captura del dueño) | % del monto (Trading MX) | Promedio **operado** de los últimos 3 meses, MXN | ≤1M 0.25 % · 1M–3M 0.20 % · 3M–5M 0.15 % · 5M–10M 0.125 % · >10M 0.10 % | No indica | Productos con arancel anual + IVA (Smart Cash Dólares 1.5 %, fondos 1 %–2.75 %) |
| **Bursanet / Actinver Trade** | PDF oficial "Bursanet Comisiones", sin fecha | % del monto | Saldo **acumulado por operaciones** de los 30 días hábiles bancarios previos, MXN | 0–1M 0.25 % · 1M–5M 0.20 % · 5M–10M 0.15 % · >10M 0.10 % | No indica | Custodia, W-8BEN, SPEI y administración en $0 |
| **IBKR Pro escalonada** | Página oficial (captura) | USD por **acción** | **Acciones** operadas en el mes | ≤300k 0.0035 · ≤3M 0.0020 · ≤20M 0.0015 · ≤100M 0.0010 · >100M 0.0005 | Mín. 0.35 USD; máx. 1 % del valor | Cargos de terceros: regulatorios, bolsa, compensación, subrogados |
| **IBKR Pro fija** | Ídem | USD por acción | Sin escalones | 0.005 | Mín. 1.00 USD; máx. 1 % | Solo regulatorios |
| **IBKR Lite** | Ídem | 0.00 USD | — | — | — | **Solo residentes de EUA** |
| **Bitso** | Página oficial (captura) | % del monto, **maker o taker** | Volumen de 30 días, MXN | <20k 0.600/0.780 % … >150M 0.100/0.130 % (9 escalones) | No indica | — |

Conclusiones:

- La comisión **no es fija**: depende de un escalón del usuario, y cada broker lo mide distinto (dinero o acciones, promedio o suma, 30 días hábiles, 30 naturales o 3 meses).
- Las fuentes **no dicen** si IBKR y Bitso cobran IVA mexicano, ni a qué escalón pertenecen los montos exactos de los límites ("De 1 millón a 5 millones"). El administrador debe confirmarlo antes de publicar.
- Un artículo de terceros (Rankia, revisado el mismo día) **no sirve como evidencia**: no tiene fuente, tiene enlaces de afiliados y cifras con errores de unidad. La evidencia debe venir del broker o de la autoridad.

### Reglas fiscales: cuándo se cobra cada una (tabla de GBM, revisada 2026-11-29)

| Evento | Retención | Tasa anual |
|---|---|---|
| Ganancia por venta de acciones | Ninguna | 10 % sobre la ganancia **neta anual**, ya restadas pérdidas y comisiones; se paga en la declaración de abril |
| Venta en corto | Ninguna | 10 % anual. El sistema no maneja posiciones cortas |
| Dividendos mexicanos | 10 % (utilidades de 2014 en adelante) | Hasta 35 % en la declaración, con acreditamiento del 30 % que pagó la emisora |
| Dividendos del SIC | 10 % extranjero con tratado (30 % sin él) + 10 % MX | Hasta 35 % |

Consecuencias para el modelo:

- El ISR cedular es una regla **anual**: no se aplica en cada venta.
- Las retenciones dependen de **condiciones**: la antigüedad de la utilidad y si el usuario tiene W-8BEN vigente.
- "Hasta 35 %" es una **tarifa progresiva por tramos**, no una tasa única.

### Requisitos

| Requisito | Por qué |
|---|---|
| R1. Vigencia por fechas | Cada periodo usa la tasa vigente en él; cambiar la de 2027 no toca 2026 |
| R2. Historial inmutable y versionado | Corregir no borra lo anterior; se sabe qué regía y quién lo publicó |
| R3. Validar y mostrar el impacto antes de aplicar | Una tasa mal capturada mueve costos, impuestos y avisos |
| R4. Mínimo privilegio y auditoría | Datos que alteran resultados financieros |
| R5. Sin redeploy | Una tasa publicada entra en vigor sin desplegar |
| R6. Escalable | Un broker, plan o jurisdicción nuevo = datos, no código |
| R7. Trazabilidad | Si el sistema calculó un monto, la operación o el resultado anual dicen con qué tasa y qué versión |
| R8. Rendimiento | Una tasa se consulta en cada importación y cálculo: debe salir de caché sin perder exactitud |
| R9. Fronteras de módulo | Un módulo nunca lee ni escribe tablas de otro; solo se comunica por puertos y eventos. Cada módulo es dueño de sus tablas, en su propio esquema |
| R10. Eventos que no se pierden y pueden salir del proceso | Un evento importante se guarda en la misma transacción que el cambio que describe, se entrega al menos una vez y, sin tocar a quien lo publica ni a quien lo escucha, puede llegar a Kafka o RabbitMQ. Es el puente a microservicios |

## Decision

**Un módulo `ratebook`, dueño exclusivo de sus tablas en el esquema `ratebook`, con dos catálogos versionados con vigencia: reglas fiscales y tarifas de broker. Los carga un administrador por API, con el flujo del [[ADR-0043]]: borrador → vista previa → publicar, permisos finos, cuatro ojos configurable y auditoría durable. Los demás módulos solo hablan con `ratebook` por su puerto de lectura y por eventos; ninguno lee sus tablas, y `ratebook` no lee las de nadie. PostgreSQL es la única fuente de verdad. Redis solo acelera (caché) y protege (idempotencia, limitador). Los cálculos usan la tasa vigente en la fecha de la operación, o del año fiscal, con el escalón del usuario, que calcula `transaction` con sus propias operaciones, y guardan la tasa aplicada.** Las variables de entorno quedan para configuración técnica; Flyway, para la carga inicial.

```
 Administrador (hoy: Postman · después: pantalla /admin/ratebook)
     │
     ▼
 ┌──────────────────────────────── backend ─────────────────────────────────┐
 │ JWT + sesión activa · /api/v1/admin/** → ADMIN · limitador (Redis)       │
 │ RatebookAdminController                  @PreAuthorize(RATEBOOK_*)       │
 │   └─► PublishRatebookUseCase                                             │
 │         BORRADOR → validar → vista previa e impacto                      │
 │         PUBLICAR → If-Match · cuatro ojos · Idempotency-Key (Redis)      │
 │           └─ PostgreSQL, 1 transacción: versión + SUPERSEDED + outbox    │
 │           └─ AFTER_COMMIT: RatebookPublishedEvent → invalidar caché      │
 │                                                                          │
 │ Consumidores, solo por @NamedInterface("api") de ratebook:               │
 │   transaction (fricción, tope del IVA, dividendos) · tax (ISR anual)     │
 │     └─► RateQueryPort → memoria → Redis → esquema ratebook               │
 │   transaction calcula el escalón con SUS tablas (esquema transaction)    │
 │   y publica RateAppliedEvent ──► ratebook lleva su conteo de uso         │
 └──────────────────────────────────────────────────────────────────────────┘
```

### D0. Fronteras de módulo (aplica a todo este ADR)

**Regla 1: solo puertos y eventos.** Un módulo usa a otro únicamente así:

| Mecanismo | Cuándo | Ejemplo en este ADR |
|---|---|---|
| **Puerto de lectura síncrono** del módulo dueño, en su `@NamedInterface` | Hace falta un dato *ahora* para calcular | `transaction` y `tax` piden la tasa vigente a `RateQueryPort` |
| **Evento** publicado por el dueño **por el outbox** (Regla 3) y escuchado después del commit | Avisar que algo cambió, sin esperar respuesta | `RatebookPublishedEvent` → cada consumidor limpia su caché; `RateAppliedEvent` → `ratebook` actualiza su conteo de uso |

Prohibido:

- leer o escribir tablas de otro módulo, incluidas consultas nativas, vistas o `JOIN` en SQL;
- referenciar entidades JPA o repositorios de otro módulo;
- llaves foráneas (`REFERENCES`) hacia tablas de otro módulo. Los ids de otros módulos se guardan como `UUID` sin restricción, y la consistencia se mantiene por eventos.

**Sin ciclos.** La dirección de dependencias es: `transaction` → `ratebook` ← `tax`. `ratebook` no depende de ningún módulo de negocio. Por eso:

- **el escalón del usuario lo calcula `transaction`**, dueño de las operaciones, con sus propias tablas. Le pasa a `ratebook` solo el número resultante (D2, D6). Si `ratebook` consultara a `transaction`, habría un ciclo;
- **el impacto de la vista previa** no cuenta operaciones en `transaction`. `ratebook` lleva su propio conteo de uso por versión y fecha, alimentado por `RateAppliedEvent` (D7). La clase del evento vive en el `@NamedInterface("api")` de `ratebook`; `transaction` y `tax` la publican al sellar una tasa.

**Regla 3: los eventos importantes pasan por el outbox.**

El proyecto ya tiene el outbox transaccional de Spring Modulith:
- Event Publication Registry en JDBC, tabla `event_publication`, creada por la migración `V2026_11_19_01` de [[ADR-0039]];
- `spring.modulith.events.republish-outstanding-events-on-restart=true` y `completion-mode=delete`;
- serialización con `spring-modulith-events-jackson`.

Este ADR lo vuelve obligatorio para los eventos importantes:

| Evento | Dueño | Importante porque… | Escuchan |
|---|---|---|---|
| `RatebookPublishedEvent` | `ratebook` | Cambia las tasas vigentes | `transaction`, `tax` (cachés derivados) |
| `RatebookWithdrawnEvent` | `ratebook` | Ídem | Ídem |
| `RateAppliedEvent` | Lo publican `transaction` y `tax` (contrato de `ratebook`) | Alimenta el impacto de la vista previa | `ratebook` (`rate_usage`) |
| `AuditTrailEvent.Durable` | `shared` | Auditoría que no puede perderse ([[ADR-0039]]) | `user` (escribe `audit_logs`) |

Cómo funciona:

1. **Se publica dentro de la transacción del cambio.** El servicio llama a `ApplicationEventPublisher` dentro de su `@Transactional`. Modulith guarda una fila por cada listener en `event_publication`, en la **misma** transacción: si el cambio se revierte, el evento también; si se confirma, el evento queda guardado aunque la aplicación se caiga un milisegundo después.
2. **Se entrega después del commit.** Los listeners se anotan con `@ApplicationModuleListener` (asíncrono, después del commit, en su propia transacción). Al terminar bien, su fila se marca completa (y se borra por `completion-mode=delete`); si falla, queda pendiente.
3. **Se reintenta.** Lo pendiente se vuelve a enviar al reiniciar. Además, un job programado reenvía, con `IncompleteEventPublications`, lo que lleve más de 5 minutos sin completarse, y se emite una métrica para alertar si algo se acumula.
4. **Entrega al menos una vez.** Por eso todo listener es **idempotente**: deduplica por `eventId` (por ejemplo, `ratebook.rate_usage_event`) o su efecto es repetible sin daño (borrar una caché).

**Contrato de eventos (para poder sacarlos del proceso sin cambios):**

- `record` inmutable en el `@NamedInterface("api")` del módulo dueño, con nombre en pasado (un hecho, no una orden).
- Campos de sobre siempre presentes: `eventId` (UUID), `occurredAt` (`Instant`, UTC), `schemaVersion` y el id del agregado (`publicationId`).
- Solo tipos simples y serializables por Jackson: ids, fechas, códigos y montos como texto decimal. Nunca entidades JPA, objetos de sesión, tokens ni datos personales más allá de ids.
- Evolución solo aditiva (campos nuevos opcionales). Un cambio incompatible es un tipo nuevo (`…V2`), y el anterior convive mientras alguien lo escuche.
- Llave de orden definida desde ahora: `kind:scope` para las publicaciones, `publicationId` para el uso. Es la llave de partición en Kafka o de ruteo en RabbitMQ.

**Puente a Kafka o RabbitMQ (sin implementar ahora):** cuando un consumidor viva fuera del proceso (otro servicio, analítica, un `ratebook` extraído como microservicio), basta con:
1. agregar `spring-modulith-events-kafka` o `spring-modulith-events-amqp`;
2. anotar el evento con `@Externalized("ratebook.publications::#{kind + ':' + scope}")`;
3. configurar el broker.

El externalizador de Modulith es un listener más del registro: hereda la misma garantía (se guarda en la transacción, se reintenta). Quien publica y los listeners internos no cambian.

**Lo que no pasa por el outbox:** avisos efímeros dentro de una sola instancia, cuya pérdida no tiene efecto (por ejemplo, limpiar una copia en memoria que de todos modos vence). El outbox es la tabla `event_publication` de la plataforma (`shared`), no de un módulo: es la única tabla que todos escriben, y solo a través de Modulith.

**Regla 2: cada módulo es dueño de sus tablas, en su propio esquema.** Todo en la misma base PostgreSQL:

| Esquema | Dueño | Tablas de este ADR |
|---|---|---|
| `ratebook` | `ratebook` | `publication`, `tax_rule`, `fee_rule`, `plan`, `broker_alias`, `rate_usage` |
| `transaction` | `transaction` | `user_broker_account` (tabla nueva) |
| `public` (heredado) | `transaction` | Columnas de sello en la tabla `transaction` existente, hasta que se mueva |
| `tax` | `tax` | El resultado anual con su sello (tabla nueva) |

Cómo se aplica:

- **Flyway:** cada migración nueva crea o altera objetos con el esquema escrito (`CREATE SCHEMA IF NOT EXISTS ratebook`, `ratebook.publication`). Se agrega `ratebook` a `spring.flyway.schemas`.
- **JPA:** `@Table(schema = "ratebook", name = "publication")`. En las pruebas con `ddl-auto` (H2 o Postgres sin Flyway), `spring.jpa.properties.hibernate.hbm2ddl.create_namespaces=true` crea los esquemas.
- **Permisos en la base (defensa en profundidad, F2):** un rol por módulo con `USAGE` y DML solo sobre su esquema. Mientras la aplicación use un solo rol de conexión, el esquema es una frontera de organización y la Regla 1 la imponen las pruebas.
- **Pruebas de arquitectura (ArchUnit y Modulith):**
  - `ModulithVerificationTest`: sin ciclos y solo por interfaces nombradas;
  - regla nueva: toda entidad JPA de un módulo declara el esquema de ese módulo;
  - regla nueva: ningún repositorio ni `@Query` nativa menciona un esquema ajeno;
  - regla nueva: ninguna clase de un módulo importa entidades ni repositorios de otro.
- **Redis**, con la misma regla: cada módulo usa solo su prefijo (`ratebook:*`, `transaction:*`).

**Los módulos existentes** (`transaction`, `portfolio`, `user`…) viven hoy en el esquema `public`, y hay acoplamientos heredados (por ejemplo, `Transaction` tiene un `@ManyToOne` hacia `User`). Moverlos a su esquema y quitar esos acoplamientos es un cambio transversal **fuera de este ADR**, con su propio ADR. Este ADR exige la regla para lo nuevo:

- `ratebook` nace completo en su esquema;
- las **tablas nuevas** de `transaction` y `tax` se crean desde ya en el esquema de su módulo (`transaction.user_broker_account`, `tax.…`). Un módulo puede tener tablas viejas en `public` y nuevas en su esquema mientras dura la migración;
- las **columnas nuevas** sobre tablas existentes (el sello en `transaction`) van donde está su tabla, y se mueven con ella;
- nada nuevo lleva llaves foráneas hacia tablas de otro módulo.

### D1. Modelo de datos: publicaciones inmutables con líneas fechadas

Encabezado común y tablas de líneas tipadas. Cada publicación es la **línea de tiempo completa** de su ámbito: incluye periodos pasados, así que la vigente responde cualquier fecha.

```sql
CREATE SCHEMA IF NOT EXISTS ratebook;

CREATE TABLE ratebook.publication (
  id               UUID PRIMARY KEY,
  kind             VARCHAR(16)  NOT NULL,     -- TAX_RULES | BROKER_FEES
  scope_key        VARCHAR(64)  NOT NULL,     -- 'MX', 'US' | 'GBM', 'ACTINVER_TRADE', 'IBKR', 'BITSO'…
  version          INTEGER      NOT NULL,
  status           VARCHAR(16)  NOT NULL,     -- DRAFT | PUBLISHED | SUPERSEDED | WITHDRAWN | DISCARDED
  source_reference VARCHAR(300) NOT NULL,     -- 'LIVA art. 1', 'Tarifario GBM (faqs) capturado 2026-11-29'
  source_url       VARCHAR(512) NOT NULL,     -- https + dominio permitido; nunca se descarga (sin SSRF)
  source_captured_at DATE       NOT NULL,     -- cuándo se capturó la fuente (el PDF de Bursanet no trae fecha)
  evidence_sha256  CHAR(64),                  -- huella del PDF o captura guardada aparte
  retroactive_reason VARCHAR(500),            -- obligatorio si cambia un periodo ya iniciado (D4)
  notes            VARCHAR(500),
  created_by UUID NOT NULL, created_at TIMESTAMPTZ NOT NULL,
  published_by UUID,        published_at TIMESTAMPTZ,
  supersedes_id    UUID REFERENCES ratebook.publication(id),
  row_version      BIGINT       NOT NULL,     -- ETag / bloqueo optimista
  UNIQUE (kind, scope_key, version)
);
CREATE UNIQUE INDEX ux_ratebook_one_published
  ON ratebook.publication (kind, scope_key) WHERE status = 'PUBLISHED';
-- created_by / published_by: ids del módulo user, sin llave foránea (D0).
```

**Reglas fiscales** (`kind = TAX_RULES`, `scope_key` = jurisdicción):

```sql
CREATE TABLE ratebook.tax_rule (
  publication_id  UUID         NOT NULL REFERENCES ratebook.publication(id),
  concept         VARCHAR(40)  NOT NULL,   -- VAT_ON_BROKERAGE | ISR_CEDULAR_EQUITY
                                           -- | DIVIDEND_WITHHOLDING_MX | DIVIDEND_WITHHOLDING_SOURCE
  region          VARCHAR(24)  NOT NULL DEFAULT 'GENERAL',  -- GENERAL | FRONTERA_NORTE | FRONTERA_SUR
  counterparty    VARCHAR(8)   NOT NULL DEFAULT 'ANY',      -- país del emisor en retenciones (US, MX…)
  condition       VARCHAR(24)  NOT NULL DEFAULT 'ANY',      -- ANY | PROFITS_FROM_2014 | TREATY_W8BEN | NO_TREATY
  rate            NUMERIC(9,6) NOT NULL,
  basis           VARCHAR(24)  NOT NULL,   -- ON_COMMISSION | ON_ANNUAL_NET_GAIN | ON_GROSS_DIVIDEND
                                           -- | ON_NET_AFTER_FOREIGN
  period          VARCHAR(16)  NOT NULL,   -- PER_TRANSACTION | PER_PAYMENT | ANNUAL
  valid_from      DATE         NOT NULL,
  valid_to        DATE,                    -- exclusiva; NULL = vigente
  legal_reference VARCHAR(200) NOT NULL,   -- 'LIVA art. 1', 'LISR art. 129', 'LISR art. 140'
  PRIMARY KEY (publication_id, concept, region, counterparty, condition, valid_from)
);
```

- `ISR_CEDULAR_EQUITY`: `basis = ON_ANNUAL_NET_GAIN`, `period = ANNUAL`. Se busca por **año fiscal** y la aplica el módulo `tax` sobre la ganancia neta del año ([[ADR-0017]]). Una venta no lleva ISR propio.
- Retenciones de dividendos: por pago (`PER_PAYMENT`) y con condición. Por ejemplo, `DIVIDEND_WITHHOLDING_SOURCE`, `counterparty = US`: 0.10 con `TREATY_W8BEN` y 0.30 con `NO_TREATY`; `DIVIDEND_WITHHOLDING_MX` 0.10 con `PROFITS_FROM_2014`. Así se cubren las dos patas de [[ADR-0031]].
- **Extensión futura (fuera de alcance):** la tarifa progresiva anual (hasta 35 %, con acreditamiento del ISR corporativo) necesita una tabla de tramos `ratebook.tax_bracket` (año, límite inferior, límite superior, cuota fija, % sobre el excedente). Solo hace falta si la app llega a estimar la declaración anual completa con dividendos acumulables.

**Tarifas de broker** (`kind = BROKER_FEES`, `scope_key` = broker):

```sql
CREATE TABLE ratebook.fee_rule (
  publication_id   UUID         NOT NULL REFERENCES ratebook.publication(id),
  plan_code        VARCHAR(32)  NOT NULL,   -- STANDARD, PRO_TIERED, PRO_FIXED, LITE…
  market           VARCHAR(16)  NOT NULL,   -- MX_BMV | MX_SIC | US_EQUITY | CRYPTO_MXN
  instrument       VARCHAR(16)  NOT NULL,   -- STOCK | ETF | CRYPTO | ANY
  component        VARCHAR(32)  NOT NULL,   -- COMMISSION_PCT | COMMISSION_PER_SHARE | COMMISSION_PER_ORDER
                                            -- | REGULATORY_SEC | REGULATORY_FINRA_TAF | PASS_THROUGH
  side             VARCHAR(8)   NOT NULL DEFAULT 'ANY',  -- BUY | SELL | ANY
  liquidity_role   VARCHAR(8)   NOT NULL DEFAULT 'ANY',  -- MAKER | TAKER | ANY (Bitso)
  tier_basis       VARCHAR(32)  NOT NULL DEFAULT 'NONE', -- NONE | AVG_TRADED_3M | SUM_TRADED_30_BUSINESS_DAYS
                                                         -- | VOLUME_30D | SHARES_MONTH
  tier_unit        VARCHAR(8),                           -- MXN | USD | SHARES
  tier_lower       NUMERIC(19,2),                        -- NULL = sin límite inferior
  tier_lower_inclusive BOOLEAN  NOT NULL DEFAULT TRUE,
  tier_upper       NUMERIC(19,2),                        -- NULL = sin límite superior
  tier_upper_inclusive BOOLEAN  NOT NULL DEFAULT TRUE,
  rate             NUMERIC(12,8),           -- fracción (0.0025) o USD por acción (0.0035)
  amount           NUMERIC(19,4),           -- monto fijo por orden
  min_per_order    NUMERIC(19,4),
  max_pct_of_trade NUMERIC(9,6),
  currency         CHAR(3)      NOT NULL,
  rounding         VARCHAR(16)  NOT NULL,   -- TRUNCATE_2 | HALF_UP_2
  vat_applies      BOOLEAN      NOT NULL,   -- servicio gravado en México; lo decide el admin con evidencia
  vat_base         VARCHAR(16),             -- RAW | ROUNDED (GBM: IVA sobre la comisión sin truncar)
  valid_from       DATE         NOT NULL,
  valid_to         DATE,
  PRIMARY KEY (publication_id, plan_code, market, instrument, component, side, liquidity_role,
               tier_basis, tier_lower, valid_from)
);

-- Requisitos del plan y nombres anteriores del broker
CREATE TABLE ratebook.plan (
  publication_id UUID NOT NULL REFERENCES ratebook.publication(id),
  plan_code      VARCHAR(32) NOT NULL,
  display_name   VARCHAR(80) NOT NULL,
  eligibility    VARCHAR(32) NOT NULL DEFAULT 'ANY',   -- ANY | US_RESIDENTS_ONLY | MX_RESIDENTS_ONLY
  PRIMARY KEY (publication_id, plan_code)
);
CREATE TABLE ratebook.broker_alias (
  alias       VARCHAR(64) PRIMARY KEY,                 -- 'BURSANET', 'Bursanet'
  broker_code VARCHAR(32) NOT NULL                     -- 'ACTINVER_TRADE'
);
```

Así se representan las tarifas revisadas, sin código nuevo:

| Broker | Cómo queda en filas |
|---|---|
| GBM | `COMMISSION_PCT`, `TRUNCATE_2`, `vat_applies`, `vat_base RAW`, `tier_basis AVG_TRADED_3M` en MXN, 5 escalones |
| Bursanet / Actinver | `COMMISSION_PCT`, `SUM_TRADED_30_BUSINESS_DAYS` en MXN, 4 escalones; los límites, inclusivos o exclusivos según lo que confirme el broker |
| IBKR Pro escalonada | `COMMISSION_PER_SHARE`, `SHARES_MONTH`, 5 escalones, `min_per_order 0.35`, `max_pct_of_trade 0.01`, más `PASS_THROUGH` |
| IBKR Pro fija | `COMMISSION_PER_SHARE 0.005`, `min 1.00`, `max 0.01`, más `REGULATORY_*` |
| IBKR Lite | `rate 0` y plan con `eligibility US_RESIDENTS_ONLY`: un usuario en México no puede elegirlo |
| Bitso | `COMMISSION_PCT` con `liquidity_role MAKER` y `TAKER`, `VOLUME_30D` en MXN, 9 escalones |

- `PASS_THROUGH`: cargos de terceros que no se pueden predecir (bolsa, compensación). Su monto sale del comprobante; con [[ADR-0045]] el costo real ya sale del neto.
- Sin `liquidity_role` en la operación (hoy no se guarda), se usa `TAKER`, la tasa más alta, y se avisa que es una estimación.
- **Fuera del tarifario de operaciones:** los cargos sobre saldo o periódicos (Smart Cash Dólares, fondos, portafolios, custodia, inactividad, intereses de margen). No pertenecen a una compra o venta: serán movimientos de efectivo del [[ADR-0030]].

### D2. Cuenta de broker del usuario y su escalón (módulo `transaction`)

La cuenta de broker y el escalón son **datos del usuario**, no del tarifario. Por eso son de `transaction`, que ya es dueño de sus operaciones. `ratebook` no conoce usuarios: solo publica tarifas y, dado un número (el escalón), dice qué tasa corresponde. Cuando exista el módulo de efectivo ([[ADR-0030]]), la cuenta de broker puede pasar a ese módulo con el mismo patrón de puerto.

```sql
CREATE TABLE transaction.user_broker_account (
  id UUID PRIMARY KEY, user_id UUID NOT NULL,
  broker_code VARCHAR(32) NOT NULL, plan_code VARCHAR(32) NOT NULL,
  residency   VARCHAR(8)  NOT NULL,                   -- MX, US… (valida la elegibilidad del plan)
  w8ben_valid_until DATE,                             -- W-8BEN vigente: retención de EUA 10 % y no 30 %
  tier_override_rate NUMERIC(12,8),                   -- corrección manual del usuario (opcional)
  valid_from DATE NOT NULL, valid_to DATE,
  created_at TIMESTAMPTZ NOT NULL, updated_at TIMESTAMPTZ NOT NULL
);
```

- El usuario elige broker y plan del catálogo (`/api/v1/me/broker-accounts`). `transaction` obtiene los planes y su `eligibility` por `RateQueryPort` y rechaza un plan que no cumpla.
- **`transaction` calcula el escalón con sus propias operaciones** (`TierMetricService`, en `transaction`). Las cuatro bases revisadas son montos o acciones **operados**. El tarifario publicado dice qué base y qué ventana usar (`tier_basis`), y `transaction` suma o promedia sus transacciones de ese broker en esa ventana:
  - GBM: promedio de 3 meses;
  - Bursanet: 30 días hábiles bancarios previos, con el calendario BMV pedido a `marketdata` por su puerto ([[ADR-0042]]);
  - IBKR: acciones del mes;
  - Bitso: volumen de 30 días.

  El resultado es solo un número (por ejemplo, 2,350,000 MXN o 410,000 acciones), que se le pasa al evaluador de `ratebook`. Ningún dato del usuario sale de `transaction` más allá de ese número.
- El cálculo solo es exacto si el usuario registra **todas** sus operaciones de ese broker. Por eso puede corregirlo (`tier_override_rate`), y su corrección manda.
- **Verificación con el comprobante:** si el comprobante imprime la tasa cobrada (GBM lo hace), esa tasa manda sobre el escalón calculado, y una diferencia se registra como aviso.
- `w8ben_valid_until` decide la condición `TREATY_W8BEN` o `NO_TREATY` de las retenciones de EUA en la fecha de pago. GBM cobra el W-8BEN y lo renueva cada 3 años; Bursanet no lo cobra.

### D3. Contrato REST de administración

Recurso `/api/v1/admin/ratebook/{kind}/{scopeKey}` (`kind` = `tax-rules` | `broker-fees`). Errores RFC 9457.

| Método y ruta | Qué hace | Seguridad adicional |
|---|---|---|
| `GET  /` | Versión vigente, borradores, historial | `RATEBOOK_READ` |
| `POST /publications` | Crea un **borrador** (copia de la vigente si no hay cuerpo) y devuelve vista previa | `RATEBOOK_WRITE`, `Idempotency-Key` |
| `PUT  /publications/{id}` | Edita un borrador | `RATEBOOK_WRITE`, `If-Match` |
| `GET  /publications/{id}` | Borrador o versión con vista previa e impacto | `RATEBOOK_READ` |
| `POST /publications/{id}/publish` | Publica | `RATEBOOK_PUBLISH`, `If-Match`, cuatro ojos |
| `POST /publications/{id}/withdraw` | Retira la vigente sin reemplazo (`reason` obligatorio) | `RATEBOOK_PUBLISH`, `If-Match` |
| `DELETE /publications/{id}` | Descarta un borrador | `RATEBOOK_WRITE` |

Lectura para usuarios autenticados: `GET /api/v1/ratebook/brokers` devuelve brokers, planes elegibles y componentes vigentes. Así el formulario puede proponer comisión e IVA.

Las tasas van como **texto decimal** (`"rate": "0.0025"`), nunca como número flotante. Ejemplo de borrador de reglas fiscales:

```json
{
  "sourceReference": "LIVA art. 1; Decreto de estímulo fiscal región fronteriza",
  "sourceUrl": "https://www.dof.gob.mx/...",
  "sourceCapturedAt": "2026-11-29",
  "rules": [
    { "concept": "VAT_ON_BROKERAGE", "region": "GENERAL", "rate": "0.16", "basis": "ON_COMMISSION",
      "period": "PER_TRANSACTION", "validFrom": "2010-01-01", "legalReference": "LIVA art. 1" },
    { "concept": "ISR_CEDULAR_EQUITY", "rate": "0.10", "basis": "ON_ANNUAL_NET_GAIN",
      "period": "ANNUAL", "validFrom": "2014-01-01", "legalReference": "LISR art. 129" },
    { "concept": "DIVIDEND_WITHHOLDING_SOURCE", "counterparty": "US", "condition": "TREATY_W8BEN",
      "rate": "0.10", "basis": "ON_GROSS_DIVIDEND", "period": "PER_PAYMENT", "validFrom": "2014-01-01",
      "legalReference": "Tratado MX-EUA" }
  ]
}
```

La vista previa devuelve las diferencias contra la vigente y el **impacto**: si es retroactivo, cuántas veces se aplicaron las reglas que cambian y qué años fiscales toca. Ese conteo sale de la proyección propia `ratebook.rate_usage` (D7), alimentada por `RateAppliedEvent`. `ratebook` nunca consulta las tablas de `transaction` ni de `tax`.

### D4. Validación de dominio (agregado `RatebookPublication`)

| Regla | Respuesta |
|---|---|
| Sin periodos traslapados para la misma llave | 422 con los traslapes |
| **Escalones completos:** para una misma llave y fecha, los rangos cubren de 0 a infinito, sin huecos ni traslapes, respetando si cada límite es inclusivo o exclusivo | 422. Atrapa el caso "De 1 millón a 5 millones" mal capturado |
| `valid_to > valid_from` | 422 |
| Rangos: IVA 0–0.30; ISR y retenciones 0–0.50; comisión porcentual ≤ 0.05; por acción ≤ 0.10 USD; monto fijo ≤ 1,000 | 422 (atrapa un "16" capturado en lugar de "0.16") |
| Tasas como texto decimal, hasta 6 decimales (8 en tarifas por acción) | 400 |
| Coherencia del componente: porcentual exige `rate`; por orden, `amount`; `PASS_THROUGH` sin tasa | 422 |
| `vat_applies = true` solo en `MX_BMV`, `MX_SIC` o con un broker mexicano en un mercado declarado gravado, con `source_reference` que lo respalde | 422 |
| `ISR_CEDULAR_EQUITY` solo con `period ANNUAL`; retenciones solo `PER_PAYMENT` | 422 |
| Cambio retroactivo (toca un periodo ya iniciado) | Solo con `retroactive_reason`; queda marcado en la auditoría y en el impacto. No recalcula nada (D6) |
| `sourceUrl`: `https` y dominio permitido por tipo (`dof.gob.mx`, `sat.gob.mx`, `irs.gov`; dominio oficial de cada broker) | 422. Se guarda como referencia, nunca se descarga |
| Textos con longitud máxima y caracteres permitidos | 422 (sin HTML ni script almacenado) |
| Campos desconocidos | 400 (`FAIL_ON_UNKNOWN_PROPERTIES`) |
| Transiciones DRAFT→PUBLISHED/DISCARDED, PUBLISHED→SUPERSEDED/WITHDRAWN | 409 |

### D5. Seguridad

| Control | Implementación |
|---|---|
| Autenticación | JWT de 15 min con `session_id` y sesión activa en BD. Sin API keys estáticas |
| Autorización en dos capas | URL `/api/v1/admin/ratebook/**` → `hasRole("ADMIN")`; método `@PreAuthorize("hasAuthority('RATEBOOK_PUBLISH')")`, etc. |
| Mínimo privilegio | `RATEBOOK_READ`, `RATEBOOK_WRITE` y `RATEBOOK_PUBLISH`, sembrados por `SecurityInitializer` como en [[ADR-0043]] |
| Cuatro ojos | `ratebook.publication.require-second-approver` (por defecto `false` mientras haya un solo administrador). Para reglas fiscales conviene activarlo en cuanto haya dos |
| Concurrencia | `If-Match` + `row_version`; índice parcial único (una vigente por ámbito) |
| Idempotencia | `Idempotency-Key` 24 h en Redis por usuario y ruta. **Sin Redis se rechaza la escritura (503)**: mejor que publicar dos veces |
| Limitador | `AdminRatebookRateLimiter extends AbstractRequestRateLimiter` (Redis): 20 escrituras por minuto por usuario; `security.admin-ratebook-rate-limit.enabled` para pruebas |
| Auditoría durable | `AuditTrailEvent.Durable` en la misma transacción (outbox). Tipos `RATEBOOK_DRAFT_CREATED`, `RATEBOOK_PUBLISHED`, `RATEBOOK_WITHDRAWN` y `RATEBOOK_ACTION_FAILED`. Descripción con tipo, ámbito, versión, diferencias y retroactividad; nunca tokens |
| Integridad en reposo | Máquina de estados; `CHECK` de rangos y estados; opcional, un disparador que rechace `UPDATE`/`DELETE` sobre filas no `DRAFT`. El usuario de la aplicación no tiene permiso de `DROP` |
| Exposición | `/api/v1/admin/**` no se enruta por el BFF público |
| Datos personales | `user_broker_account` solo se lee y escribe con `findByIdAndUserId` (sin IDOR) |
| Errores y logs | `ProblemDetail`; logs con ids y conteos, no el JSON completo |
| Pendiente heredado | IP de auditoría falsificable hasta [[ADR-0038]]; el actor sale del JWT |

### D6. Cómo se usan las tasas

- **Lo único que `ratebook` expone** (`@NamedInterface("api")`). Los consumidores no ven entidades ni repositorios:

  | Elemento | Tipo | Uso |
  |---|---|---|
  | `RateQueryPort.taxRule(jurisdiction, concept, region, counterparty, condition, date)` | Puerto de lectura | Regla fiscal vigente (DTO inmutable con tasa y versión) |
  | `RateQueryPort.feeSchedule(broker, plan, market, instrument, side, liquidityRole, date)` | Puerto de lectura | Tarifa vigente, con su `tier_basis` y la versión |
  | `RateQueryPort.plans(broker, date)` · `resolveBroker(alias)` | Puerto de lectura | Planes y su elegibilidad; alias → broker |
  | `FeeScheduleEvaluator.evaluate(schedule, tierMetric, order, vatRule)` | Función pura | Calcula comisión, IVA y desglose con el escalón que le pasa el consumidor |
  | `RatebookPublishedEvent(kind, scope, publicationId)` | Evento emitido | Los consumidores limpian sus cachés derivados |
  | `RateAppliedEvent(publicationId, ruleKey, appliedOn)` | Evento que **publican los consumidores** | `ratebook` actualiza su conteo de uso (`rate_usage`) para el impacto de la vista previa |

- **Flujo de una importación, sin cruzar tablas:**
  1. `transaction` pide la tarifa a `RateQueryPort` y recibe su `tier_basis`.
  2. Con sus propias tablas calcula el escalón (`TierMetricService`); si el usuario lo corrigió o el comprobante trae la tasa, eso manda.
  3. Llama a `FeeScheduleEvaluator` con el escalón y la regla de IVA.
  4. Sella la operación en sus tablas y, **en la misma transacción**, publica `RateAppliedEvent` por el outbox.
  5. Después del commit, Modulith lo entrega a `ratebook`, que suma el uso de forma idempotente.
- **Fecha que manda:** la de la operación ([[ADR-0013]]); para el ISR, el año fiscal; para las retenciones, la fecha de pago.
- **Los montos mandan ([[ADR-0045]]):** publicar una tasa **nunca recalcula** lo registrado. Solo afecta lo que se calcule desde ese momento:
  - importar un comprobante;
  - proponer comisión e IVA en el alta;
  - validar el tope del IVA;
  - calcular una retención o el ISR de un año.
  Volver a calcular algo pasado es una acción explícita, nunca un efecto lateral.
- **Sello (R7):**
  - **por operación:** cuando el sistema calcula la comisión o el IVA, la operación guarda `applied_commission_rate`, `applied_vat_rate`, `applied_fee_publication_id` y `applied_tax_publication_id`. Nulos si los montos vienen del usuario o del comprobante;
  - **por resultado anual:** el cálculo del ISR de un año guarda la tasa cedular y la versión de la regla que usó. No se sella en cada venta, porque una venta no lleva ISR propio;
  - **por pago de dividendo:** cada retención guarda su tasa, su condición (`TREATY_W8BEN` o `NO_TREATY`) y la versión.
- **Evaluador** `FeeScheduleEvaluator` (dominio, sin E/S): elige el escalón, aplica componentes, mínimos, máximos, redondeo e IVA de la regla fiscal vigente. La regla de GBM queda como datos y reemplaza el cálculo fijo de `GbmFrictionCalculator`.
- **Sin regla vigente:** no se inventa una tasa. La fricción no propone montos, el tope del IVA cae al legal general y el ISR del año queda "sin tasa publicada".

### D7. Almacenamiento y caché

**PostgreSQL es la única fuente de verdad. Redis acelera y protege, pero nunca es la fuente de una tasa: si se pierde completo, no se pierde ningún dato.**

| Dato | Módulo dueño | PostgreSQL (esquema) | Redis |
|---|---|---|---|
| Publicaciones, reglas, planes, alias | `ratebook` | ✅ `ratebook`, inmutable al publicarse | Copia en caché (`ratebook:*`) |
| Conteo de uso por versión y fecha (`rate_usage`) | `ratebook` | ✅ `ratebook`, proyección alimentada por `RateAppliedEvent` | — |
| Cuenta de broker del usuario (plan, residencia, W-8BEN, corrección) | `transaction` | ✅ `transaction` | — |
| Sello de la tasa aplicada a la operación / a la retención | `transaction` | ✅ Tabla `transaction` (hoy en `public`) | — |
| Sello del resultado anual de ISR | `tax` | ✅ `tax` | — |
| Auditoría (`audit_logs` + outbox) | Compartido vía `AuditTrailEvent` | ✅ En la misma transacción que la publicación | — |
| Escalón calculado del usuario | `transaction` | Se calcula con sus tablas | Caché del día (`transaction:*`) |
| `Idempotency-Key` del administrador | `ratebook` | — | ✅ 24 h |
| Contador del limitador | `ratebook` | — | ✅ |

```sql
CREATE TABLE ratebook.rate_usage (
  publication_id UUID        NOT NULL REFERENCES ratebook.publication(id),
  rule_key       VARCHAR(160) NOT NULL,   -- llave de la regla (concepto/región/… o plan/mercado/componente/…)
  applied_on     DATE        NOT NULL,    -- fecha de la operación o del año fiscal a la que se aplicó
  usage_count    BIGINT      NOT NULL,
  PRIMARY KEY (publication_id, rule_key, applied_on)
);
CREATE TABLE ratebook.rate_usage_event (  -- deduplicación de eventos
  event_id    UUID PRIMARY KEY,
  received_at TIMESTAMPTZ NOT NULL
);
```

`rate_usage` es una proyección: si se pierde o se atrasa, solo afecta el número de impacto de la vista previa, nunca un cálculo. Se puede reconstruir publicando de nuevo los eventos desde el outbox. Se incrementa de forma idempotente por `(publication_id, rule_key, applied_on, event_id)`, para que un evento repetido no cuente dos veces.

**Escritura (publicar):**

1. Redis: limitador e idempotencia.
2. PostgreSQL, en **una** transacción:
   - la versión anterior pasa a `SUPERSEDED` y la nueva a `PUBLISHED` (el índice único parcial impide dos vigentes);
   - `RatebookPublishedEvent` y `AuditTrailEvent.Durable` entran al outbox (`event_publication`).
3. Después del `COMMIT`, Modulith entrega `RatebookPublishedEvent`:
   - `ratebook` borra su puntero de versión vigente en Redis;
   - cada consumidor limpia sus propios cachés derivados.

   Si un listener falla, su entrega queda pendiente y se reintenta (Regla 3). `ratebook` nunca toca llaves de otro módulo.

**Varias instancias:** un evento dentro del proceso solo llega a la instancia que publicó. Por eso la memoria de cada instancia guarda **solo contenido inmutable por id**, que nunca queda viejo, y el puntero de versión vigente vive en Redis, compartido. Si una instancia tiene una copia del puntero en memoria, vence en 60 s como máximo. El día que los eventos salgan a Kafka o RabbitMQ (Regla 3), cada instancia podrá suscribirse y limpiar su memoria al instante.

Primero se escribe la base y después se invalida la caché: Redis nunca sirve una versión que no existe en PostgreSQL.

**Lectura (tres niveles):** memoria de la instancia → Redis (compartido entre instancias) → PostgreSQL, que vuelve a llenar los otros dos.

Llaves, con la misma convención `módulo:entidad:…` que ya usa el proyecto (`portfolio:equity:…`, `auth:rt:…`, `catalog:entry:…`, `marketdata:quote:…`, verificado en Redis el 2026-11-29):

| Llave | Contenido | Vencimiento |
|---|---|---|
| `ratebook:pub:{publicationId}` | Reglas completas de una versión publicada | **Ninguno**: lo publicado no cambia, así que la copia no puede quedar vieja |
| `ratebook:current:{kind}:{scope}` | Id de la versión vigente | 60 s, y se borra al publicar |
| `transaction:tier-metric:{userId}:{broker}:{tierBasis}:{fecha}` | Escalón calculado del usuario ese día (**de `transaction`**) | Fin del día. `transaction` la borra al registrar, editar o borrar una operación de ese broker, dentro de su propio módulo |

Cada módulo escribe solo bajo su prefijo. Las llaves llevan solo ids y fechas, nunca tokens ni datos personales.

**Índices** para que el escalón se calcule rápido y la consulta por fecha sea directa:

- `transaction (user_id, broker, transaction_date)`, en las tablas de `transaction`;
- `ratebook.fee_rule (publication_id, plan_code, market, component, valid_from)`;
- `ratebook.tax_rule (publication_id, concept, valid_from)`.

**Si algo falla:**

| Falla | Cálculos (lectura) | Publicación del administrador |
|---|---|---|
| Redis caído | Siguen: memoria o PostgreSQL, más lento | 503: no se garantiza idempotencia ni límite |
| PostgreSQL caído | Lo cacheado se sigue leyendo; lo demás falla | 503; no se escribe nada en ningún lado |
| Redis con datos alterados | Daño acotado: el puntero vence en 60 s y la copia se reconstruye desde la base | No aplica: Redis no es fuente de escrituras |

En producción, Redis (Render Key Value) va con contraseña y TLS.

### D8. Arranque, transición y retiro de la configuración

**F0, arreglo inmediato e independiente:** leer la tasa impresa en el comprobante de GBM ("Comisión 0.25%") y pasarla al calculador, que ya acepta una tasa por operación, en vez de suponer el 0.25 %. Corrige el desglose y el `REQUIERE_REVISION` falso de los usuarios en escalones menores.

Después:

1. Migración Flyway con la **carga inicial** como v1 `PUBLISHED` del usuario de sistema:
   - IVA general y fronterizo;
   - ISR cedular anual;
   - retenciones con sus condiciones;
   - tarifas de GBM, Bursanet/Actinver, IBKR y Bitso;
   - alias `BURSANET → ACTINVER_TRADE`.

   Cada fuente con su `source_captured_at` y `evidence_sha256`. **Antes de publicar, el administrador confirma:**
   - las fechas de vigencia legales;
   - el IVA de IBKR y de Bitso;
   - si los límites de los escalones son inclusivos o exclusivos.
2. Los consumidores pasan a `RateQueryPort` y `FeeScheduleEvaluator`, y `transaction` empieza a calcular el escalón. Durante una versión conviven con las propiedades: si `ratebook` no responde, se usa la propiedad y se registra un `WARN`.
3. Se retiran `friction.gbm.*`, `dividend.tax.*`, `tax.cedular-rate.*`, `FrictionRates.standard()` y el 16 % fijo de `ManualIvaPolicy`.

Las variables de entorno quedan para lo técnico: limitador, `require-second-approver` y TTL del puntero.

## Options Considered

### A. Variables de entorno o propiedades (lo de hoy)

| Dimensión | Evaluación |
|---|---|
| Complejidad | Muy baja |
| Vigencia, historial, escalones | No existen: fallan R1, R2 y R6 |
| Seguridad | Quien entra al panel de despliegue cambia una tasa fiscal sin rastro |

**Descartada** como fuente de datos: una variable de entorno es para configuración y secretos.

### B. SQL directo en la base

**Descartada:** credenciales de producción, sin validación ni auditoría, y `UPDATE` sobre lo histórico.

### C. Archivo versionado o migración Flyway (GitOps)

Revisión gratis por PR, pero cada tasa espera un despliegue (falla R5) y un PR no muestra el impacto. **Solo para la carga inicial.**

### D. API de administración con publicaciones versionadas y vigencia (elegida)

| Dimensión | Evaluación |
|---|---|
| Complejidad | Media: un módulo, cinco tablas de referencia, la cuenta del usuario, un evaluador y el molde del [[ADR-0043]] |
| Seguridad | La mejor de las opciones: dos capas de autorización, permisos finos, cuatro ojos, idempotencia, auditoría durable, validación de dominio |
| Escalabilidad | Broker, plan, mercado o jurisdicción nuevos = datos. Lectura en caché de tres niveles, inmutable por versión |
| Familiaridad | Alta: mismo molde que el calendario oficial |

### E. Pantalla `/admin/ratebook`

Capa sobre D (tabla editable, diferencias, "Publicar"). Se construye cuando la API esté estable; mientras tanto, Postman.

### F. Servicio externo de configuración

Propaga sin redeploy, pero no da vigencia por fechas, validación de dominio ni auditoría con evidencia, y agrega una dependencia. **Descartada.**

## Trade-off Analysis

- **D contra A:** A es gratis hoy, pero el día que cambie una tasa reescribiría en silencio el ISR de años pasados y no diría quién la cambió.
- **Tablas tipadas contra JSON genérico:** un `jsonb` es más flexible, pero no permite validar traslapes y huecos de escalones ni consultar por fecha en SQL. Las columnas de escalón y los componentes cubren los cuatro brokers revisados.
- **Escalón calculado contra declarado:** el calculado no pide nada al usuario y se verifica con la tasa impresa en el comprobante. Pero depende de que registre todas sus operaciones de ese broker, por eso queda la corrección manual.
- **Caché sin vencimiento por versión contra caché con TTL corto:** lo publicado es inmutable, así que guardarlo por id sin vencimiento es seguro. Solo el puntero de vigencia necesita TTL e invalidación.
- **Escalón en `transaction` contra escalón en `ratebook`:** calcularlo en `ratebook` lo obligaría a leer las operaciones de otro módulo, o a mantener una copia de ellas, y crearía un ciclo de dependencias. Calcularlo donde viven los datos y pasar solo el número deja a `ratebook` sin datos de usuarios, que es más simple y más seguro.
- **Impacto por proyección propia contra consulta a `transaction`:** la proyección `rate_usage` cuesta un evento y una tabla, y puede atrasarse unos segundos. A cambio, `ratebook` no depende de nadie y la vista previa funciona aunque `transaction` cambie su esquema interno.
- **Esquema por módulo contra prefijo en el nombre de la tabla:** un prefijo (`ratebook_…`) no se puede reforzar con permisos de la base. Un esquema permite dar a cada módulo un rol con acceso solo al suyo, y deja el camino listo para separar bases si un módulo lo necesita.
- **Outbox de Modulith contra publicar directo a un broker contra eventos solo en memoria:**
  - publicar directo a Kafka desde el servicio tiene el problema de la doble escritura: si la base confirma y el broker falla, o al revés, el evento y el dato se separan;
  - los eventos solo en memoria se pierden si la aplicación cae justo después del commit.

  El outbox guarda el evento con el dato en una transacción, cuesta una tabla que ya existe, y deja el broker como un detalle de configuración para cuando haga falta.
- **Rechazar publicaciones sin Redis contra aceptarlas:** se pierde disponibilidad del administrador durante una caída de Redis, a cambio de no duplicar publicaciones. Los cálculos no se afectan.

## Consequences

**Más fácil:**
- Una reforma fiscal es una versión con fecha futura que entra en vigor sola.
- Un broker nuevo es su tarifario.
- Cada monto calculado dice con qué tasa y versión se calculó.
- Cada usuario paga en el cálculo lo que le corresponde a su escalón.

**Más difícil:**
- Un módulo nuevo, su caché de tres niveles y sus pruebas de seguridad.
- Mantener los tarifarios al día; conviene un recordatorio como el del calendario.
- Durante la transición conviven propiedades y tarifario.

**A revisar:**
- Tarifa progresiva anual por tramos (`ratebook.tax_bracket`).
- Cargos sobre saldo y periódicos con el módulo de efectivo ([[ADR-0030]]).
- Guardar `liquidity_role` en las operaciones de cripto.
- Tarifas propias del usuario fuera del catálogo (`CUSTOM`).
- Verificar en [[ADR-0017]] si la ganancia de acciones usa el costo promedio **actualizado por inflación** (INPC), como las constancias de las casas de bolsa.
- **ADR transversal de esquemas por módulo:** mover las tablas existentes de `public` al esquema de su módulo, quitar las llaves foráneas y los `@ManyToOne` entre módulos (por ejemplo, `Transaction → User`) y crear un rol de base por módulo.
- Mover `user_broker_account` al módulo de efectivo cuando exista ([[ADR-0030]]).
- Externalizar los eventos a Kafka o RabbitMQ (Regla 3) cuando aparezca el primer consumidor fuera del proceso, o cuando haya varias instancias y convenga limpiar su memoria al instante.
- Revisar que los listeners ya existentes del proyecto que usan `@TransactionalEventListener` con `@Async` sigan el mismo contrato (idempotencia, sobre del evento), para que también puedan externalizarse.
- IP confiable en la auditoría ([[ADR-0038]]).

## Action Items

### F0 — Arreglo inmediato (independiente)
1. [x] Parser del comprobante GBM: leer el porcentaje de comisión; importador: pasarlo al calculador. Prueba con un comprobante al 0.20 %. (Implementado el 2026-11-29, sin commit.)
   - `GbmEquityConfirmationParser` lee "Comisión 0.20%" en `ParsedGbmEquityConfirmationRow.commissionRatePercent`.
   - `GbmEquityImportService.commissionRateOf` la convierte a fracción. Una tasa nula, ≤ 0 o > 1 % se descarta y se usa la configurada.
   - `ImportedStockTransactionRequest.commissionRate` → `BrokerTicket.gbmMexicanEquity(…, commissionRate, …)` → `GbmFrictionCalculator.mexicanEquity`, que ya aceptaba la tasa.
   - Pruebas en `GbmEquityConfirmationParserTest`, `FrictionCalculatorPortTest` (al 0.20 % queda `OK`; con la configurada, `REQUIERE_REVISION`) y `GbmEquityImportServiceTest`.
   - Las importaciones viejas no se recalculan solas. Reimportar el comprobante recalcula la comisión con su tasa solo si la operación todavía no tiene neto guardado ([[ADR-0045]] F3).

### F1 — Módulo y administración
Implementada el 2026-11-29, sin commit. Cómo se prueba: `RatebookRulesTest`, `RatebookEventsSerializationTest`, `RatebookAdminSecurityTest`, `RatebookModuleArchitectureTest`, `RatebookModuleModulithTest` y `RatebookAdminPublicationIT` (Postgres y Redis reales, Flyway, `ddl-auto=validate`).

2. [x] Módulo `ratebook` con `@NamedInterface("api")` como única superficie pública: `RateQueryPort`, `RatebookKind` y los tres eventos, solo con tipos del JDK. Pruebas de arquitectura (D0):
   - Modulith sin ciclos; `ratebook` no depende de `transaction`, `tax`, `portfolio`, `marketdata` ni `asset`;
   - entidades con `@Table(schema = "ratebook")`;
   - otros módulos solo llegan por `ratebook.api`;
   - la costura con `user` (auditoría, usuario actual) queda en los adaptadores.

   `hibernate.hbm2ddl.create_namespaces=true` en `application-test.properties`.
3. [x] Migración `V2026_11_29_03__ratebook.sql`: esquema `ratebook` con `publication`, `tax_rule`, `fee_rule`, `plan`, `broker_alias`, `rate_usage` y `rate_usage_event`; índice único parcial de una publicada por ámbito, CHECK, CHECK de `audit_logs` y alias (Bursanet → `ACTINVER_TRADE`). Sin llaves foráneas fuera del esquema.
   - **Desviación:** la carga inicial v1 (D8.1) entra como **borrador**, no publicada. El administrador la revisa contra sus fuentes y la publica por la API. Hasta entonces `RateQueryPort` responde vacío y los consumidores siguen con las propiedades (D8.2). Pendiente de confirmar al revisarla: IVA de IBKR y Bitso, límites de escalón y redondeo e IVA de Actinver.
   - **Desviación:** sin `spring.flyway.schemas`. La migración crea el esquema y Flyway conserva su tabla de historial en `public`.
4. [x] Reglas de D4 en `RatebookRules` y `RatebookDiff`; estados en `RatebookPublicationEntity`. Pruebas de huecos y traslapes de escalones, límites inclusivos y exclusivos, rangos, vigencias traslapadas, ISR anual, IVA solo en BMV/SIC, dominio oficial, texto sin marcado y retroactividad (cerrar a futuro no lo es; cambiar una tasa ya vigente, sí).
5. [x] `RatebookAdminController` + `RatebookPublicationService`: borrador (sin líneas copia la vigente), vista previa con impacto desde `rate_usage`, editar, publicar, retirar y descartar; `ETag`/`If-Match`; contrato estricto (tasas como texto, campo desconocido = 400).
   - **Desviación:** la `Idempotency-Key` se guarda en la propia publicación (`created_by`, `idempotency_key`), como en [[ADR-0043]], y no en Redis. Así una caída de Redis no bloquea publicar.
6. [x] Seguridad: permisos `RATEBOOK_READ/WRITE/PUBLISH` sembrados en `ROLE_ADMIN`, regla de URL, `@PreAuthorize`, `AdminRatebookRateLimiter` (`security.admin-ratebook-rate-limit.*`) y cuatro ojos (`ratebook.publication.require-second-approver`, apagado por omisión).
7. [x] Eventos por el outbox (D0, Regla 3):
   - contratos `RatebookPublishedEvent`, `RatebookWithdrawnEvent` y `RateAppliedEvent` en `ratebook.api`, con su sobre (`eventId`, `occurredAt`, `schemaVersion`) y llave de orden;
   - publicación dentro de la transacción;
   - `RatebookCacheInvalidationListener` y `RateAppliedListener` con `@ApplicationModuleListener`; la proyección deduplica por `eventId` en `rate_usage_event`;
   - `OutboxResubmissionJob` en `shared`: reenvía lo pendiente de más de 5 minutos y expone la métrica `outbox.publications.incomplete`;
   - auditoría durable por `AuditLogService` (tipos `RATEBOOK_*`);
   - caché de tres niveles (memoria → Redis → PostgreSQL) con invalidación por evento (D7).
7b. [ ] Pruebas de eventos:
   - [x] el evento se entrega y se completa en `event_publication` (IT);
   - [x] el evento no sale si la transacción se revierte (IT);
   - [x] un evento repetido no cuenta dos veces (IT);
   - [x] los eventos se serializan y deserializan igual con Jackson (`RatebookEventsSerializationTest`);
   - [ ] un listener que falla deja la entrega pendiente y se completa al reenviar. Pendiente: necesita una falla transitoria controlada en la prueba.
8. [x] Pruebas: `RatebookAdminSecurityTest` (401, 403 por rol y por permiso, 400 por Idempotency-Key, tasa numérica, campo desconocido, decimal mal formado y tipo de catálogo, 412, 422 y 428) e IT con Postgres y Redis, Flyway y `ddl-auto=validate`.
   - **Desviación:** no hay 503 sin Redis. Redis solo es caché: si falla, la lectura sigue contra PostgreSQL y publicar no lo necesita.
9. [x] Colección Postman `postman/CryptoPortfolio_RatebookAdmin.postman_collection.json`.

### F2 — Consumidores
Implementada el 2026-11-29, sin commit. Nada cambia hasta publicar la carga inicial: sin versión publicada, cada consumidor usa sus propiedades y deja un `WARN` (D8.2). Cómo se prueba: `FeeScheduleEvaluatorTest`, `TierMetricServiceTest`, `RatebookFrictionServiceTest`, `RateStampServiceTest`, `DividendWithholdingRateResolverTest`, `AnnualEquityTaxRatebookTest` y `ManualIvaPolicyTest`.

10. [x] `FeeScheduleEvaluator` en `ratebook.api`: función pura, solo tipos del JDK. Elige el escalón y aplica tasa o monto, mínimo, tope y redondeo; el IVA va sobre la base `RAW` o `ROUNDED`. Nunca inventa un monto: un `PASS_THROUGH`, un IVA sin regla o un escalón que no cubre la métrica quedan como aviso y `complete=false`.
    - La regla GBM como datos da los mismos centavos que `GbmFrictionCalculator` (prueba parametrizada).
    - Ejemplos de Actinver (mitad hacia arriba, IVA sobre lo redondeado), IBKR (por acción, mínimo y tope del 1 %; Pro fija con mínimo de 1 USD) y Bitso (maker/taker, frontera del escalón).
10b. [x] `TierMetricService` en `transaction`: promedio de 3 meses (GBM), 30 días hábiles con el calendario de la BMV (Bursanet), volumen de 30 días (Bitso) y acciones del mes (IBKR). Solo cuenta lo operado con ese broker (alias resueltos por `RateQueryPort`) y en la unidad del escalón; la ventana termina el día anterior a la operación.
    - `RateStampService` sella y publica `RateAppliedEvent` en la misma transacción, una vez por regla; un dividendo ya sellado con las mismas tasas no se vuelve a contar.
    - **Desviación:** sin la caché `transaction:tier-metric:*`. Con el índice `(user_id, broker, transaction_date)` la suma es barata y una caché tendría que invalidarse con cada operación nueva o editada. Se agrega si la métrica aparece en un perfil de rendimiento.
11. [x] `transaction`:
    - **importación de GBM:** tarifa publicada y escalón del usuario; manda la tasa impresa en el comprobante (F0), y una diferencia con el escalón calculado queda como `WARN`. Un trade del SIC usa la tarifa de la BMV si la versión no los separa. DriveWealth no cambia: sus cargos se leen del comprobante;
    - **alta:** `GET /api/v1/me/transactions/fee-quote` propone comisión e IVA con su versión, escalón y avisos. Responde `available=false` con `NO_PUBLISHED_SCHEDULE` o `PLAN_REQUIRED` (IBKR tiene varios planes);
    - **tope del IVA:** la tasa general publicada en la fecha de la operación; sin regla, el 16 % legal. Solo se consulta si hay IVA capturado;
    - **retención de dividendos:** origen (`TREATY_W8BEN` 10 % / `NO_TREATY` 30 %) y local por la regla vigente en la fecha de pago, respetando su base (bruto o neto de la extranjera). Hasta que exista la cuenta de broker con su W-8BEN (F3), se supone `TREATY_W8BEN`: es lo que ya hacía el sistema y lo que cobra GBM. Si falta la regla de origen o la mexicana, se usa completa la de las propiedades: no se mezclan;
    - **sello:** migración `V2026_11_29_04__transaction_rate_stamp.sql` con `applied_commission_rate`, `applied_vat_rate`, `applied_fee_publication_id`, `applied_tax_publication_id`, el índice `(user_id, broker, transaction_date)` y las columnas de sello de `dividend_detail`. Unos montos nuevos borran el sello anterior (`applyFriction`).
    - **Desviación:** con la tasa del comprobante se sella esa tasa (no nula) y sin versión del tarifario, y solo cuenta como uso la regla del IVA. Así se sabe con qué tasa se calculó, sin atribuirle la comisión al tarifario.
12. [x] `tax`: ISR cedular de bolsa desde la regla publicada al 1 de enero del año fiscal. Cada línea del reporte lleva `rateSource` (`RATEBOOK` o `CONFIGURATION`), `ratePublicationId` y `rateVersion`.
    - **Desviación:** el reporte anual se calcula al pedirlo y no se guarda, así que no publica `RateAppliedEvent`: contaría un uso por cada consulta. Se publicará cuando el resultado anual se guarde ([[ADR-0017]], chunk 2).
13. [ ] Convivencia con las propiedades (D8.2): [x] hecha en fricción de GBM, tope del IVA, retenciones e ISR. Retiro (D8.3): [ ] pendiente, después de una versión en producción con la carga inicial publicada sin `WARN` de respaldo. Se retiran `friction.gbm.*`, `dividend.tax.*`, `tax.cedular-rate.*`, `FrictionRates.standard()`, el 16 % de `ManualIvaPolicy` (también lo usa `GbmFrictionCalculator.manual`) y `DividendTaxRates.standard()`.

### F3 — Usuario y pantallas
14. [ ] `transaction.user_broker_account` (esquema `transaction`, sin llave foránea a `users`) + `/api/v1/me/broker-accounts` (plan elegible, residencia, W-8BEN, corrección del escalón) y `GET /api/v1/ratebook/brokers`.
15. [ ] Frontend: el formulario propone comisión e IVA según broker, plan y escalón.
16. [ ] Frontend: pantalla `/admin/ratebook` sobre la API.
