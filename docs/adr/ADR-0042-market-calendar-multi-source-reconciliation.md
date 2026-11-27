# ADR-0042: Calendario de mercados multi-fuente con procedencia y conciliación

**Status:** Accepted (rev. 1, aprobado 2026-11-26) — F1 a F4 implementadas (Londres pendiente de ADR-0040 F4b), sin commit
**Date:** 2026-11-26
**Deciders:** Aristeo Ortiz (dueño del producto y del backend)
**Relacionados:** ADR-0012 (calendarios NYSE/BMV, `market_holiday`), ADR-0040 F4/F4b (calendario por MIC, `BmvHolidayRules`, Londres), ADR-0034 rev. 2 (almacén de cierres diarios), ADR-0039 (auditoría asíncrona), ADR-0043 (publicación administrada del calendario oficial)

**Rev. 1 (2026-11-26):**
1. API Ninjas como fuente fuerte del año en curso.
2. El portal BMV como fuente oficial, publicada por un administrador (detalle en ADR-0043).
3. Nota sobre Londres.
4. FMP siempre con `from` y `to`.
5. FMP pide desde un día antes porque `from` excluye su propio día.

## Context

El calendario de días sin sesión decide tres cosas: si un mercado está abierto (`/market/status` y la sesión de cada posición), cuál fue la última sesión terminada (hasta dónde descarga el almacén de cierres) y qué barras son sesiones reales en la gráfica.

Hoy el calendario de la BMV no viene de ninguna fuente externa:

| Pieza | Origen | Límite |
|---|---|---|
| `market_holiday` (MX_BMV) | Seed de Flyway (2026) y `MarketHolidaySyncService`, que genera el año en curso y el siguiente con `BmvHolidayRules` | Solo dos años. Los cierres de años anteriores no tienen calendario guardado |
| `BmvHolidayRules` | Reglas en código: LFT art. 74, días inhábiles de la CNBV, Pascua | No conoce días extraordinarios. Antes de 2006 (feriados no recorridos a lunes) da fechas falsas |
| `market_holiday` (US_EQUITY) | Seed y proveedores (Finnhub, Massive) con `@Order` y fallback | Solo próximos festivos y un solo proveedor a la vez: el primero que responde gana, sin contraste |

El síntoma que lo destapó: DataBursatil manda barras en festivos de la BMV repitiendo el cierre anterior (16-sep, 2-nov y 16-nov-2026 de BIMBOA) y el almacén las guardó como sesiones.

Como solución inmediata se agregó un filtro **al guardar** (`TradingSessionQueryService.isClosedDay` con las reglas como respaldo oculto). Funciona, pero tiene dos defectos de diseño:

1. **Es irreversible.** Si el calendario marca por error un día como festivo, la barra real se descarta y no se vuelve a pedir porque el tramo ya está cubierto. Si falta un festivo, la barra fantasma se queda para siempre.
2. **Una sola fuente implícita.** Las reglas deciden solas, sin procedencia ni forma de corregirlas.

### Verificación en vivo (2026-11-26)

**FMP `GET /stable/holidays-by-exchange`**

| Consulta | Resultado |
|---|---|
| `exchange=MEX` (sin rango) | 11 filas, últimos 12 meses (2025-12-12 a 2026-11-16) |
| `exchange=MEX&from=2006-01-01&to=2026-12-31` | 147 filas, **2012-09-16 a 2026-12-25**: una sola llamada trae todo el histórico |
| `exchange=MEX&from=2026-01-01&to=2027-12-31` | Sin 2027: FMP aún no publica el año siguiente de la BMV |
| `exchange=NYSE&from=2024-01-01&to=2027-12-31` | 49 filas, incluye 2027 y 9 cierres anticipados (13:00) |
| `exchange=NASDAQ`, `exchange=LSE` | Cubiertos, con medio día (`adjCloseTime`) |
| `exchange=XMEX` | 400 "Invalid Exchange Provided": FMP usa códigos propios (MEX, NYSE, NASDAQ, LSE), no MIC |

Detalles del contrato que el adaptador debe absorber:
- 10 filas de MEX caen en sábado o domingo (feriados que no se recorren): no son cierres de sesión.
- El esquema varía por bolsa. MEX trae `isClosed: true`. NYSE/NASDAQ/LSE traen `isClosed: null`, `isFullyClosed: false` y `adjCloseTime: "13:00"` en medio día.
- **Sin `from`/`to` solo devuelve los últimos 12 meses hasta hoy**, sin festivos futuros: la llamada sin rango omite el 2026-12-25, que con `from=2026-11-20&to=2027-01-31` sí aparece. Justo lo que el sistema necesita (¿hay sesión mañana?) es lo que falta.
- **`from` excluye su propio día; `to` lo incluye:**

| Rango pedido | Devuelve |
|---|---|
| `from=2015-04-30&to=2015-05-31` | 2015-05-01 y 2015-05-05 |
| `from=2015-05-01&to=2015-05-31` | solo 2015-05-05 (falta el 1 de mayo) |
| `from=2015-05-01&to=2015-05-05` | 2015-05-05 (`to` sí se incluye) |

**API Ninjas `GET https://api.api-ninjas.com/v2/holidays?country=MX` (2026)**

Es un calendario **de país**, no de bolsa. Llave en el header `X-Api-Key`. El plan gratis solo da el año en curso; otros años (2005–2039) requieren plan Premium. Respuestas compartidas por el usuario:

| Tipo | Fechas 2026 |
|---|---|
| `PUBLIC_HOLIDAY` | 01-ene, 02-feb, 16-mar, 01-may, 16-sep, 16-nov, 25-dic (7) |
| `BANK_HOLIDAY` | 02-abr, 03-abr, 02-nov, 12-dic (4) |

**Portal BMV, "Días no laborables BMV 2026"** (captura del usuario): 01-ene, 02-feb, 16-mar, 02-abr, 03-abr, 01-may, 16-sep, 02-nov, 16-nov, 12-dic y 25-dic (11).

| Comparación 2026 | Resultado |
|---|---|
| API Ninjas `PUBLIC_HOLIDAY` + `BANK_HOLIDAY` contra el portal BMV | **11 de 11**, sin sobrantes ni faltantes |
| API Ninjas solo `PUBLIC_HOLIDAY` | Faltan los 4 días bancarios (Jueves y Viernes Santo, 2-nov, 12-dic) |
| `market_holiday` (reglas) contra el portal BMV | 10 de 10 días hábiles; el 12-dic cae en sábado y no tiene sesión |

La BMV cierra los días **inhábiles bancarios** de la CNBV, no solo los festivos de la ley laboral. Por eso un calendario de país solo coincide con la bolsa si se toman juntas las dos categorías.

**FMP contra `BmvHolidayRules`, días entre semana, año por año**

| Años | Resultado |
|---|---|
| 2014, 2016–2026 | Idénticos |
| 2015 | FMP agrega 2015-05-05 "Cinco de Mayo" |
| 2012–2013 | FMP omite 7 festivos (su histórico empieza a mitad de 2012) |

**Banxico (FIX, serie SF43718) como árbitro.** Banxico no publica FIX en día inhábil bancario, y la BMV opera en días hábiles bancarios:

| Fecha | FIX publicado | Conclusión | Quién acertó |
|---|---|---|---|
| 2015-05-05 | Sí | La BMV operó | Reglas (FMP tiene un falso festivo) |
| 2013-01-01, 2013-02-04 | No | Festivos | Reglas (FMP incompleto) |
| 2012-04-05, 2012-04-06 | No | Festivos | Reglas (FMP incompleto) |
| 2025-12-12 | No | Festivo | Ambos |

**Conclusión:** ninguna fuente es perfecta sola. Cada una tiene un punto ciego:
- **FMP:** tiene un falso positivo y huecos antes de 2014.
- **Las reglas:** no verían un día extraordinario.
- **Banxico:** solo sirve para días ya pasados.
- **API Ninjas:** solo da el año en curso en el plan gratis.
- **El portal BMV:** es la autoridad, pero no tiene API.

La solución profesional es tratar cada fuente como un **testigo** y decidir con evidencia, no por orden de llegada.

## Decision

El calendario de mercado pasa a ser un **modelo de lectura conciliado** a partir de **observaciones con procedencia** de varias fuentes.

```
              ┌──────────────────────── marketdata ────────────────────────┐
              │                                                            │
 FMP ─────────┤                                                            │
 API Ninjas ──┤                                                            │
 BMV rules ───┤  HolidayCalendarSource   ┌──────────────────────────────┐  │
 Banxico FIX ─┼─ (port.out, 1 adaptador ─▶ market_holiday_observation   │  │
 Finnhub ─────┤   por fuente)            │ (evidencia: mercado, fecha,  │  │
 Massive ─────┤                          │  fuente, veredicto)          │  │
 BMV_OFFICIAL ┤  (admin, ADR-0043)       └──────────────┬───────────────┘  │
 MANUAL ──────┤  (ajuste de un día)                     │                  │
 (próximo) ───┘                                         │                  │
              │                       MarketCalendarReconciler (dominio puro)
              │                         política por mercado: quórum, veto, │
              │                         override → CONFIRMED / PROVISIONAL /│
              │                         DISPUTED                            │
              │                                         │                  │
              │                          ┌──────────────▼───────────────┐  │
              │                          │ market_holiday (modelo de    │  │
              │                          │ lectura: solo días aplicados,│  │
              │                          │ con status y fuentes)        │  │
              │                          └──────────────┬───────────────┘  │
              │      MarketCalendarChangedEvent ◀───────┤                  │
              │      (invalida cachés)                  │                  │
              │                 TradingCalendarService / TradingSessionQueryPort
              └─────────────────────────────────────────┼──────────────────┘
                                                        │
                   portfolio: DailyPriceHistoryStore filtra AL LEER
```

### D1. Un puerto por fuente, con rango

`HolidayCalendarSource` (port.out de `marketdata`) reemplaza a `MarketHolidayProviderPort`, que solo sabía de EUA y no tenía rango:

```java
public interface HolidayCalendarSource {
  String sourceId();                         // FMP, API_NINJAS, BMV_RULES, BANXICO_FIX, FINNHUB, MASSIVE
  boolean supports(Market market);
  SourceKind kind();                         // EXCHANGE_PROVIDER, COUNTRY_CALENDAR, RULES, EVIDENCE
  List<HolidayObservation> observe(Market market, LocalDate from, LocalDate to);
}

record HolidayObservation(
    Market market, LocalDate date, String sourceId,
    Verdict verdict,                          // CLOSED, EARLY_CLOSE, OPEN
    LocalTime earlyClose, String name) {}
```

- **`FmpHolidayCalendarSource`**:
  - Traduce `Market` al código de FMP (MX_BMV→MEX, US_EQUITY→NYSE; más adelante UK→LSE).
  - Normaliza las variantes del esquema: `isClosed`/`isFullyClosed`/`adjCloseTime`.
  - Descarta fines de semana.
  - **Siempre envía `from` y `to`**: sin rango, FMP no da festivos futuros.
  - **Pide desde un día antes** (`from = desde − 1 día`) porque FMP excluye el día de `from`, y luego recorta al rango pedido.
  - Credencial `fmp.api-key` vía `@Value` (ya existe); la URL con `apikey` nunca se loguea.
- **`ApiNinjasHolidaySource`** (`kind = COUNTRY_CALENDAR`):
  - Traduce `Market` al país: MX_BMV→`MX`; más adelante UK→`GB`. **No soporta `US_EQUITY`**: el calendario federal no coincide con la bolsa (el Viernes Santo cierra sin ser festivo federal; Columbus Day y Veterans Day abre).
  - Una sola llamada **sin filtro de tipo** (`country=MX`), quedándose solo con `PUBLIC_HOLIDAY` y `BANK_HOLIDAY`. Descarta `OBSERVANCE`, `CHRISTIAN_HOLIDAY`, etc. y los fines de semana.
  - Solo emite `CLOSED`, **nunca `OPEN`**: que una fecha no venga no prueba que la bolsa abrió.
  - Plan gratis: solo consulta el año en curso. Si el rango pide otro año, devuelve vacío sin llamar.
  - Credencial `api-ninjas.api-key=${API_NINJAS_KEY:}` vía `@Value`, en el header `X-Api-Key`, nunca en logs. Sin llave → `isConfigured() == false` y la fuente se omite.
- **`BmvRulesHolidaySource`**: envuelve `BmvHolidayRules`. Solo desde 2006 y solo para la BMV. Deja de ser un respaldo oculto en `TradingSessionQueryService` y pasa a ser un testigo más.
- **`BanxicoFixEvidenceSource`**: para días hábiles ya pasados, FIX publicado da `OPEN` y FIX ausente da `CLOSED`. No predice el futuro.
- **`BMV_OFFICIAL`** no es un adaptador que llame a nadie. Son las observaciones que escribe la **publicación administrada** del calendario oficial (ADR-0043).
  - El portal BMV no tiene API, y leerlo con un programa (scraping) se rompería sin aviso. Por eso lo captura un administrador cada diciembre, con borrador, vista previa, publicación versionada y auditoría.
  - Es la única fuente que publica la **lista completa** del año: al publicarse, cada día hábil del año que no aparece se registra como `OPEN`.
- Finnhub y Massive se migran al nuevo puerto (F4), y el siguiente proveedor que se integre es solo un adaptador más.

### D2. Evidencia persistida con procedencia

```sql
CREATE TABLE market_holiday_observation (
    market        VARCHAR(16) NOT NULL,
    holiday_date  DATE        NOT NULL,
    source        VARCHAR(24) NOT NULL,     -- FMP, API_NINJAS, BMV_RULES, BANXICO_FIX, FINNHUB, MASSIVE, BMV_OFFICIAL, SEED, MANUAL
    verdict       VARCHAR(12) NOT NULL,     -- CLOSED, EARLY_CLOSE, OPEN
    early_close   TIME        NULL,
    name          VARCHAR(80) NULL,
    observed_at   TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (market, holiday_date, source)
);

ALTER TABLE market_holiday
    ADD COLUMN status      VARCHAR(12)  NOT NULL DEFAULT 'CONFIRMED', -- CONFIRMED, PROVISIONAL, OVERRIDE
    ADD COLUMN sources     VARCHAR(120) NOT NULL DEFAULT 'SEED',      -- p. ej. 'FMP,BMV_RULES,BANXICO_FIX'
    ADD COLUMN resolved_at TIMESTAMPTZ  NULL;
```

- Una observación por (mercado, fecha, fuente), con upsert. La evidencia permite **recalcular** el calendario si cambia la política, sin volver a llamar a nadie.
- Las filas sembradas por Flyway pasan a observaciones `SEED`. Así no se pierde nada y conservan su procedencia.
- `market_holiday` sigue siendo la única tabla que leen `TradingCalendarService` y compañía. Contiene **solo los días aplicados**: los consumidores actuales no cambian.

### D3. Política de conciliación (dominio puro, por mercado)

`MarketCalendarReconciler` decide por fecha con toda la evidencia de esa fecha:

| Regla | Evidencia | Resultado |
|---|---|---|
| R1 Ajuste de un día | Hay observación `MANUAL` activa (ADR-0043 D2) | Gana siempre, `OVERRIDE`. Sirve para abrir un falso festivo o cerrar uno extraordinario anunciado por la bolsa |
| R2 Veto del pasado (MX) | Día pasado y Banxico `OPEN` | **No es festivo**. Si otra fuente decía `CLOSED`, queda la disputa registrada (caso del 5-may-2015). Lo ocurrido gana sobre lo planeado, incluso sobre el calendario oficial; si choca con él, se genera alerta |
| R3 Calendario oficial | Hay publicación `BMV_OFFICIAL` vigente del año | Decide `CLOSED` **y** `OPEN` para todo el año: `CONFIRMED`. Si FMP o API Ninjas difieren, gana el oficial y la diferencia se registra como disputa informativa |
| R4 Confirmación | 2 o más fuentes independientes dicen `CLOSED`/`EARLY_CLOSE`, sin veto | `CONFIRMED` |
| R5 Testigo único | 1 fuente dice cerrado y ninguna lo contradice | `PROVISIONAL`, **se aplica** y se re-evalúa cuando llegue más evidencia (Banxico al día siguiente) |
| R6 Contradicción | Fuentes discrepan sin poder vetar (futuro, sin calendario oficial) | `DISPUTED`, no se aplica, alerta |

Notas:
- "Independientes": FMP-NYSE y FMP-NASDAQ cuentan como una sola fuente.
- **Una ausencia no es contradicción.** FMP y API Ninjas solo emiten `CLOSED`. Que una fecha no venga en una de ellas no la cuenta como `OPEN` (API Ninjas no ve años fuera del plan gratis, FMP no tenía 2012–2013). Solo Banxico, el calendario oficial y un ajuste manual pueden afirmar `OPEN`.
- API Ninjas cuenta para la confirmación de R4 en la BMV (verificado 11 de 11 contra el portal en 2026). Para EUA no participa.
- En EUA no hay árbitro tipo Banxico ni calendario oficial cargado: aplican R1, R4, R5 y R6. R3 aplicará a EUA o Londres en cuanto se publique su calendario con ADR-0043.
- Para el medio día (`EARLY_CLOSE`) gana la hora de cierre más temprana entre fuentes que coinciden.
- Los `DISPUTED` no entran a `market_holiday`. Se cuentan en una métrica y se listan en el endpoint de administración (D7).

Papel de cada fuente en la BMV según la época:

| Época | Manda | Confirman (R4) | Último recurso |
|---|---|---|---|
| Año siguiente | Calendario oficial (R3), cuando el administrador lo publica | FMP, cuando lo publique | Reglas |
| Año en curso | Calendario oficial (R3) | FMP, API Ninjas, reglas | Reglas |
| Días pasados 2012–hoy | Banxico (R2) | FMP, reglas | Reglas |
| Días pasados 2006–2011 | Banxico (R2) | — (FMP empieza en 2012-09) | Reglas |

Con la evidencia de hoy, la política da:
- 2014–2026 `CONFIRMED` (FMP + reglas; Banxico confirma lo pasado y API Ninjas lo corrobora en 2026);
- 2015-05-05 abierto, con la disputa registrada;
- 2012–2013 confirmados por reglas + Banxico.

### D4. Ciclo de ingesta

| Job | Cuándo | Rango | Fuentes |
|---|---|---|---|
| Backfill | Al arrancar si falta, idempotente | MX: 2006 → año siguiente. US: lo que den las fuentes | Reglas, FMP (una llamada por mercado), Banxico por bloques |
| Refresco | Mensual (día 1, 03:00) | [hoy − 1 año, hoy + 2 años]; API Ninjas solo el año en curso | FMP, API Ninjas, reglas, Finnhub, Massive |
| Verificación | Diaria, después de la publicación del FIX | Día hábil anterior | Banxico |
| Publicación oficial | Cuando el administrador publica (ADR-0043) | El año publicado | `BMV_OFFICIAL` |

- Cada corrida escribe observaciones, concilia las fechas tocadas y aplica el diff a `market_holiday` en una transacción.
- Cada fuente falla de forma aislada: si FMP cae, las demás siguen y el calendario no se vacía.
- Cupo: FMP gasta 1 llamada por mercado por corrida (cabe en el plan gratuito). API Ninjas, 1 llamada por mercado al mes. Banxico, 1 llamada por rango.

### D5. Cambios propagados por evento

Cuando el diff no está vacío, se publica `MarketCalendarChangedEvent(market, fechas)` (Spring `ApplicationEventPublisher`, `AFTER_COMMIT`). `TradingCalendarService` invalida su caché, que hoy solo se limpia al cambiar de día.

### D6. El almacén guarda crudo y filtra al leer (reemplaza el filtro al guardar)

`DailyPriceHistoryStore` vuelve a guardar lo que manda el proveedor (ADR-0034 D2: el almacén guarda hechos crudos) y **excluye los días sin sesión al servir la serie**, con `TradingSessionQueryPort.isClosedDay`, que lee el calendario conciliado y deja de usar reglas ocultas.

Por qué al leer y no al guardar:
- **Las correcciones se propagan en ambos sentidos.** Si un festivo resulta falso (como el 5-may-2015), la barra real ya está guardada y reaparece sola. Al guardar se habría perdido para siempre.
- **No hay limpieza de datos.** Las barras fantasma que ya existen (las tres de BIMBOA) dejan de mostrarse sin `DELETE`.
- **El costo es mínimo.** El calendario está en memoria (un `Map<LocalDate, Holiday>` por mercado), así que es una búsqueda por barra.

### D7. Administración y auditoría

El diseño completo vive en **ADR-0043**, que reemplaza el esbozo original de este punto (`PUT .../{date}` y `PUT ?dryRun=true`). En resumen:
- **Recurso:** `/api/v1/admin/market-calendars/{market}`.
- **Calendario oficial anual:** borrador → vista previa → publicación versionada e inmutable.
- **Ajustes de un día** con evidencia (observación `MANUAL`, R1).
- **Consulta del estado del año:** fuentes, disputas y cobertura.
- **Seguridad:** permisos `MARKET_CALENDAR_READ/WRITE/PUBLISH` más `ROLE_ADMIN`, ETag/`If-Match` e `Idempotency-Key`.
- **Auditoría** durable (ADR-0039).
- **Recordatorio** cada diciembre si falta el calendario oficial del año siguiente.

### D8. Observabilidad

| Métrica | Etiquetas | Para qué |
|---|---|---|
| `marketdata.calendar.source.fetch` | `source`, `outcome` (ok, empty, error, unauthorized) | Detectar una fuente caída o una credencial vencida |
| `marketdata.calendar.disputes` | `market` | Alertar si aparece una discrepancia nueva |
| `marketdata.calendar.provisional` | `market` | Días aplicados con un solo testigo |
| `marketdata.calendar.coverage.until` | `market` | Último año con calendario: alerta si no cubre el año siguiente |
| `marketdata.calendar.official.missing` | `market`, `year` | Desde el 1 de diciembre, 1 si falta el calendario oficial del año siguiente (ADR-0043 D7) |

Log `WARN` por cada disputa, con mercado, fecha y fuentes, sin credenciales.

## Options Considered

### A. Multi-fuente con evidencia y conciliación (elegida)
| Dimensión | Evaluación |
|---|---|
| Complejidad | Media: un puerto, una tabla de evidencia, un conciliador puro |
| Exactitud | La más alta: cada error de una fuente lo atrapa otra (verificado con 2015-05-05 y 2012–2013) |
| Extensibilidad | Un proveedor nuevo es un adaptador; la política no cambia |
| Operación | Disputas visibles y corregibles con override auditado |

### B. FMP como única fuente (reemplazar las reglas)
| Dimensión | Evaluación |
|---|---|
| Complejidad | Baja |
| Exactitud | Media: falso festivo 2015-05-05 (descartaría una sesión real) y huecos antes de 2014. Sin 2027 de la BMV todavía. Sin rango no da futuros y `from` excluye su propio día: un adaptador ingenuo pierde festivos sin aviso |
| Riesgo | Si FMP cae o vence la llave, el calendario deja de crecer |

### C. Fuentes en cadena con `@Order` (el patrón actual de EUA)
| Dimensión | Evaluación |
|---|---|
| Complejidad | Baja, ya existe |
| Exactitud | La de la primera fuente que responda; los errores no se detectan |
| Extensibilidad | Agregar fuentes no mejora la exactitud, solo la disponibilidad |

### D. Solo reglas (estado actual de la BMV)
| Dimensión | Evaluación |
|---|---|
| Complejidad | Mínima |
| Exactitud | Alta en 2006–2026, pero ciega ante días extraordinarios y sin procedencia |

## Trade-off Analysis

- **API Ninjas en plan gratis contra Premium.** Gratis cubre el año en curso, que es donde un tercer voto aporta. El histórico ya lo resuelven Banxico, FMP y las reglas, y el año siguiente lo resuelve el calendario oficial. Pagar Premium solo por la BMV no se justifica. Se revisa si Londres (GB) necesita años anteriores.
- **Calendario oficial capturado a mano contra scraping del portal.** Leer el portal con un programa ahorra unos 5 minutos al año, pero se rompe sin aviso al primer rediseño y mete errores sin revisión. Capturarlo con borrador y vista previa (ADR-0043) cuesta una tarea anual y da la fuente de más autoridad.
- **A contra B/C.** Una cadena elige a quién creer por orden de configuración. La conciliación elige por evidencia. Con datos reales, la cadena "FMP primero" habría borrado la sesión del 5-may-2015 de cualquier gráfica que la incluya. El costo de A es una tabla y un componente de dominio sin I/O, fácil de probar.
- **Aplicar un testigo único (R4) contra exigir quórum siempre.** Un día extraordinario decretado con poca anticipación casi siempre lo verá primero una sola fuente. No aplicarlo mostraría el mercado "abierto" un día cerrado. Por eso se aplica como `PROVISIONAL`. En la BMV, Banxico lo confirma o lo veta al día siguiente. En EUA queda visible en la métrica.
- **Filtrar al leer contra al guardar.** Al leer cuesta una búsqueda en memoria por barra y guarda filas que no se muestran. A cambio, el calendario se puede corregir sin perder datos ni hacer migraciones de limpieza.

## Consequences

- **Más fácil:** integrar el siguiente proveedor (otro adaptador); explicar por qué un día está cerrado (columna `sources`); corregir un error sin desplegar (override); cubrir cualquier año que pida la gráfica de "Todo".
- **Más difícil:** hay dos tablas de calendario (evidencia y modelo de lectura), y la política de conciliación debe tener pruebas por cada regla.
- **Se retira:** `MarketHolidayProviderPort` y la cadena `@Order` de EUA (F4); el respaldo oculto de reglas en `TradingSessionQueryService`; el filtro al guardar de `DailyPriceHistoryStore`. Las tres barras fantasma de BIMBOA dejan de mostrarse sin borrarlas.
- **A revisar:**
  - **Londres (ADR-0040 F4b).** La bolsa de Londres cierra exactamente los *bank holidays* de Inglaterra y Gales. Hay dos testigos:
    - FMP `exchange=LSE`, con medio día;
    - `ApiNinjasHolidaySource` con `country=GB`, que ahí sería un testigo fuerte de país.

    Antes de integrarlo hay que verificar cómo etiqueta API Ninjas los festivos que solo aplican a Escocia o Irlanda del Norte (posiblemente `STATE_HOLIDAY`) y excluirlos. Si hace falta, el calendario oficial de la LSE se publica con el mismo flujo de ADR-0043.
  - Un árbitro para EUA equivalente a Banxico, si las disputas en EUA lo justifican.
  - Repetir la comparación contra el portal cuando la BMV publique 2027, para confirmar que API Ninjas sigue coincidiendo.

## Action Items

**F1. Evidencia y conciliación (sin cambiar a los consumidores)** — implementada 2026-11-26
1. [x] Migración `V2026_11_26_01`: `market_holiday_observation` y columnas `status`/`sources`/`resolved_at`; las filas existentes pasan a observaciones `SEED`.
2. [x] Puerto `HolidayCalendarSource` + `HolidaySnapshot` (con la cobertura real de cada fuente) y modelo `HolidayObservation`/`HolidayVerdict`/`HolidaySource`.
3. [x] `FmpHolidayCalendarSource` (mapeo de códigos, normalización del esquema, sin fines de semana, siempre con `from`/`to` y `from` un día antes) y `BmvRulesHolidaySource`.
   - **Adelantado de F2:** `BanxicoFixEvidenceSource` (solo la fuente; la verificación diaria sigue en F2). Sin Banxico, F1 habría aplicado como provisional el falso festivo de FMP del 5-may-2015, y el filtro al guardar que sigue vivo hasta F3 habría descartado esa sesión real.
4. [x] `MarketCalendarReconciler` con pruebas por regla R1–R6, usando los casos reales de este ADR como fixtures. Incluye que una ausencia en FMP o API Ninjas no cuente como `OPEN`.
5. [x] `MarketCalendarIngestionService` + `MarketCalendarWriter`:
   - backfill idempotente al primer arranque (BMV desde 2006) y refresco mensual;
   - diff aplicado en una transacción, sin llamadas a proveedores dentro de ella;
   - en F1 solo gestiona `MX_BMV` (`marketdata.calendar.ingestion.markets`): EUA sigue con `MarketHolidaySyncService`, que ya no toca la BMV, hasta F4.
6. [x] `FmpHolidaysCredentialsIT` en `com.mx.cryptomonitor.integration.marketdata`:
   - token vigente;
   - contrato JSON de MEX y NYSE;
   - **`from` exclusivo:** con `from=2015-05-01` no viene el 1 de mayo y con `from=2015-04-30` sí;
   - **sin rango no hay futuros.**

   Si FMP cambia ese comportamiento, el test avisa. DoD: `mvn test -Dtest=*CredentialsIT`.

**F2. Árbitro y operación** — implementada 2026-11-26
7. [x] Verificación diaria con Banxico (R2): `MarketCalendarIngestionService.dailyVerification`, lunes a viernes 13:30 CDMX, últimos 10 días, solo fuentes `EVIDENCE`.
8. [x] Publicación administrada del calendario oficial y ajustes de un día (D7 → ADR-0043 F1/F2), con auditoría (ADR-0039) y métricas (D8): `marketdata.calendar.source.fetch`, `.disputes`, `.provisional`, `.coverage.until`, `.official.missing`, `.publication.published`, `.override.active`.
9. [x] Regla R3 en el conciliador (ya estaba desde F1). La publicación escribe la lista completa del año: `CLOSED` en los días listados y `OPEN` en el resto de los días hábiles.

**F3. Consumidores**
10. [x] `MarketCalendarChangedEvent` (en `port.out`, con los días tocados): lo publica `MarketCalendarWriter` solo si cambió `market_holiday`. `TradingCalendarService` descarta el caché de ese mercado después del commit (`@TransactionalEventListener(AFTER_COMMIT)`). Así una publicación oficial o un ajuste se ven al momento.
11. [x] `TradingSessionQueryService.isClosedDay` lee solo el calendario conciliado (se retiró el respaldo de `BmvHolidayRules`).
12. [x] `DailyPriceHistoryStore`: se retiró el filtro al guardar y se filtra al servir la serie (D6). Las tres barras fantasma de BIMBOA (16-sep, 2-nov y 16-nov-2026) quedan en la base y dejan de mostrarse sin `DELETE`.

**F4. Más fuentes** — implementada 2026-11-26 salvo Londres
13. [x] `ApiNinjasHolidaySource` para MX_BMV:
   - propiedad `api-ninjas.api-key=${API_NINJAS_KEY:}`;
   - solo `PUBLIC_HOLIDAY` + `BANK_HOLIDAY`;
   - solo `CLOSED`;
   - solo el año en curso.
14. [x] `ApiNinjasCredentialsIT` en `com.mx.cryptomonitor.integration.marketdata`:
   - llave vigente (401/403 = llave faltante o revocada);
   - contrato JSON (`date`, `name`, `type`);
   - que el año en curso de `MX` traiga ambas categorías.

   DoD: `mvn test -Dtest=*CredentialsIT`.
15. [x] Finnhub y Massive implementan `HolidayCalendarSource`, y **EUA entra a la conciliación** (`marketdata.calendar.ingestion.markets=MX_BMV,US_EQUITY`):
   - testigos de EUA: FMP, Finnhub, Massive y `SEED`;
   - cada proveedor solo responde por la ventana que publica (Finnhub, unos años; Massive, de hoy a su último festivo), con `HolidaySnapshot.withinPublishedWindow`, para no borrar lo que dijo de otros años;
   - un 4xx/5xx ahora lanza excepción (antes devolvía lista vacía);
   - se retiraron `MarketHolidayProviderPort`, `MarketHolidayData` y `MarketHolidaySyncService` (que además venía apagado: `marketdata.holiday-sync.enabled` nunca se configuró);
   - el histórico de EUA se da por cargado si FMP tiene evidencia de hace más de dos años.
16. [ ] **Bloqueado:** Londres (FMP `LSE` + API Ninjas `GB` sin festivos solo escoceses o norirlandeses). `Market` no tiene ese mercado; entra con ADR-0040 F4b. Ya está preparado: `ApiNinjasHolidaySource.country()` y el mapeo de códigos de FMP son el único punto a extender.
