# ADR-0049: Servicio de terminología financiera (Terminology Service) en el backend

**Status:** Proposed (2026-12-03). F1 y F2 implementadas sin commit. El PO firmó el 2026-12-03 los 9 conceptos "en uso"; los otros 6 siguen en `draft`.
**Date:** 2026-12-03
**Deciders:** Aristeo Ortiz (dueño del producto y del backend); equipo frontend (consumidor, vía la sesión "Gestión de vocabulario financiero")
**Módulo:** nuevo módulo `terminology`
**Relacionado:** frontend `docs/product/financial-terminology/` — Epic EPIC-FT (FT-09, FT-10, FT-11, FT-13), PRD FTS, FDRS v0.1 (FDR-01..06), glosario v0.1 (FT-03); ADR-0048 del frontend (i18n con next-intl); [[ADR-0010]] (moneda de presentación); [[ADR-0047]] (molde de módulo con esquema propio)

> La numeración se comparte con el frontend: el ADR-0048 es suyo (i18n) y su PRD reserva el 0049 para este servicio.

## Context

### El problema

La interfaz llamaba a la misma cifra con dos nombres, o le daba a una cifra el nombre de otra:

- "Ganancia histórica" y "Ganancia total" mostraban la misma cifra, que en realidad era solo la ganancia no realizada.
- "Costo promedio" mostraba el total comprado histórico.

Además mezclaba idiomas (`/en` con textos en español y `/es` con textos en inglés). El frontend deducía el significado de cada campo por su nombre. Lo corrigió en `81d70f9`, pero falta una fuente única que diga qué concepto es cada cifra y cómo se llama según el idioma, el país y el tipo de activo.

### Decisión previa del dueño

D1 de la Epic (Q1 del FDRS, Q3 del PRD): ¿el servicio nace en el BFF de Next.js o en Spring Boot? **Respuesta: en Spring Boot** (instrucción del dueño, 2026-12-03). El BFF actúa como proxy con caché y los componentes no cambian (PRD P2).

### El contrato ya lo fijó el consumidor

El FDRS v0.1 define el contrato del lado del frontend. La sesión del frontend lo confirmó el 2026-12-03:

| Punto | Acordado |
|---|---|
| Forma principal | **Paquete por contexto** (FDR-01), no una clave suelta por petición |
| Ejes del contexto | `locale` (`es`/`en`) y `region` (ISO-3166 alfa-2) **separados**; nunca `"es-MX"` en un solo campo |
| Frases de UI | **No van al servicio.** Una frase como "split.description" vive en `messages/*.json` (next-intl/Tolgee), con variables ICU que reciben los términos `fin.shares` y `fin.corporateAction.split` |
| Concepto suelto | `GET /api/v1/terminology/concepts/{id}` (FDR-03), para herramientas, contrato y Tolgee |
| Acceso | Público, sin datos personales. El navegador nunca llama al backend: todo pasa por el BFF desde pocas IPs, así que el límite por IP debe ser alto |
| Errores | RFC 9457 con los miembros `errorCode` y `traceId` (los parsea `problem-details.ts`) |
| Validación | Zod en el BFF. Los campos requeridos siempre están presentes y llevan `null` explícito. Los campos nuevos se toleran (minor); los faltantes o con otro tipo rompen el contrato (major) |

El ejemplo inicial del dueño, `{"key":"stock_split.description","locale":"es-MX","domain":"investing","value":"..."}`, se descarta como forma del contrato. Su contenido queda cubierto por la definición del concepto `fin.corporateAction.split` y por la frase de UI en el frontend.

## Decision

### D1. Módulo `terminology`, hexagonal, sin superficie Java pública

```
terminology/
├── application/
│   ├── dto/response/      # TerminologyBundleResponse, ConceptDetailResponse (records)
│   ├── port/in/           # GetTerminologyBundleUseCase, GetConceptUseCase
│   └── service/           # TerminologyCatalogService (snapshot), TerminologyQueryService, TerminologyContextParser
├── domain/
│   ├── exception/
│   ├── model/             # entidades JPA de solo lectura + dominio puro (TermResolver, TerminologyCatalog…)
│   └── repository/
└── infrastructure/inbound/rest/   # controlador, Problem Details, limitador
```

Ningún otro módulo usa el servicio en esta fase, así que no hay paquete `api`. Cuando el backend necesite términos (correos, PDFs y CSV, PRD P2), se agrega `terminology.api` con un puerto de solo tipos del JDK, igual que `ratebook.api`.

### D2. Esquema propio y edición solo por migración revisada

Las tablas viven en el esquema `terminology` y no tienen llaves foráneas a otros esquemas (ADR-0047 D0, R9).

| Tabla | Contenido |
|---|---|
| `concept` | ID estable `fin.*`, `status` (`DRAFT`/`APPROVED`/`DEPRECATED`/`RETIRED`), `concept_version` semver, `replaced_by`, cálculo (`computation_method`, `source_fields`, `inflation_adjusted`) |
| `concept_variant` | `locale` + ejes opcionales `region`, `asset_class`, `domain`, `investor_level`; `label`, `short_label`, `definition`. Una variante por combinación de ejes |
| `concept_not_equivalent` | Pares de conceptos que **no** son lo mismo (p. ej. total invertido ≠ costo abierto) |
| `forbidden_term` | Término prohibido por `locale`, `region` opcional y `concept_id` opcional, con alcance `ALL_TEXT` o `LABEL_ONLY` |
| `bundle_release` | Versión semver del paquete y changelog legible |

En el MVP no hay API de edición (FDRS non-goal, PRD §3). Un cambio de término es una **migración Flyway nueva revisada en PR**:

- El diff de la migración es el changelog de antes y después (R4).
- La migración inserta una fila nueva en `bundle_release`.
- La aprobación del PO también es una migración, la que cambia `status` a `APPROVED`. Así la firma queda en git.

### D3. Resolución contextual determinista

Para cada concepto servible (`APPROVED` o `DEPRECATED`) y un contexto `(locale, region, domain, assetClass, level)`:

1. **Candidatas:** las variantes del idioma pedido cuyos ejes son `null` o iguales a los del contexto.
2. **Puntaje por especificidad**, en el orden del PRD: nivel (8) > assetClass (4) > dominio (2) > región (1). Cada combinación de ejes da un puntaje distinto y la base de datos impide dos variantes con los mismos ejes. Por eso la misma entrada siempre da la misma salida.
3. **Términos prohibidos:** se descarta cualquier variante que contenga un término prohibido para ese idioma, región y concepto, y se pasa a la siguiente. La comparación ignora mayúsculas y acentos, y busca la palabra completa.
4. **Respaldo de idioma:** si no queda ninguna variante en el idioma pedido, se repite con `en`. Se registra como término faltante (log y métrica `terminology.term.fallback`).
5. Si ni así hay variante, el concepto **no se sirve** y se registra como error. Nunca se devuelve el ID como `label` ni un texto vacío.

`resolvedFrom` informa los ejes de la variante elegida. La cadena es extensible: un eje nuevo es una columna y un peso.

### D4. Contrato HTTP (FDR-01, FDR-02, FDR-03, FDR-06)

**`GET /api/v1/terminology?locale=es&region=MX&domain=portfolio&assetClass=equity&level=default`**

- `locale` y `domain` son obligatorios; `region`, `assetClass` y `level` (por defecto `default`) son opcionales.
- Un parámetro desconocido, repetido o con valor inválido responde `400` con `errorCode: TERMINOLOGY_INVALID_CONTEXT`, nunca un paquete vacío. `region` debe venir en mayúsculas y ser un código ISO-3166 existente, para que cada contexto tenga una sola URL de caché.
- El cuerpo sigue el JSON Schema publicado en `docs/contracts/terminology/terminology-bundle.v1.schema.json`. `terms` va ordenado por ID: dos respuestas con la misma versión y contexto son idénticas byte a byte.
- Cada término trae `status` (`approved` o `deprecated`) y `replacedBy` (ID `fin.*` o `null`). Así el BFF sigue mostrando un término obsoleto y registra a qué migrar sin llamar a `/concepts/{id}` (revisión del frontend, 2026-12-04).
- `context.level` es un enum (`default` en v1) y `resolvedFrom` usa enums cerrados para `assetClass` y `level`, para que Zod no acepte cualquier texto.
- **Versionado y ruta:** minor = conceptos o campos nuevos; patch = etiquetas o definiciones. Un cambio de forma (major) se publica en `/api/v2/terminology`, y `/api/v1` sigue sirviendo la forma 1.x durante la ventana de retiro. Bajo `/api/v1` el `version` siempre tiene major 1, y el BFF trata otro major como error de contrato. Por eso una migración nunca sube el major de `bundle_release` sin el código y la ruta nuevos.
- Cabeceras:
  - `ETag: "tv-{version}-{hash}"`, fuerte. El hash es SHA-256 del cuerpo, truncado a 16 hex, así que cambia aunque alguien olvide subir la versión.
  - `Cache-Control: public, max-age=300, stale-while-revalidate=86400`.
  - `If-None-Match` con un ETag vigente responde `304` sin cuerpo.
  - No hace falta `Vary` por contexto: el contexto va en la URL, que ya es la llave de caché.

**`GET /api/v1/terminology/concepts/{id}`**

- Devuelve el concepto completo, borradores incluidos con su `status`: cálculo, `notEquivalentTo`, todas las variantes y `replacedBy`.
- Un ID inexistente responde `404` (`TERMINOLOGY_CONCEPT_NOT_FOUND`). Un concepto retirado responde `410` (`TERMINOLOGY_CONCEPT_RETIRED`) con el miembro `replacedBy`.
- **Enmienda 2026-12-04 (S4, acordado con el frontend):** un ID fuera de `^fin(\.[a-z][A-Za-z]*)+$` o de más de 100 caracteres responde `400` (`TERMINOLOGY_INVALID_CONCEPT_ID`) sin consultar el catálogo. Antes respondía 404. El BFF valida el mismo patrón antes de armar la URL. Un 400 sin cuerpo JSON puede venir del contenedor HTTP (p. ej. `%2F` en la ruta); el cliente lo trata como error de petición.

**Texto plano (enmienda 2026-12-04, S1):** `label`, `short`, `definition`, `term` y `computation.method` son texto plano, sin HTML ni Markdown. La migración `V2026_12_04_02__terminology_plain_text.sql` rechaza `<` y `>` con CHECKs, y el contrato lo fija con el patrón `^[^<>]*$`. El frontend nunca los inserta como HTML (regla de lint). Son dos capas contra XSS almacenado vía migración.

**Artefactos del contrato (enmienda 2026-12-04, C2 y S2):**

- `docs/contracts/terminology/terminology-concepts.v1.json`: espacios con su dueño (ADR-0050 D2) e IDs con su `status` y `replacedBy`. El frontend genera de ahí la unión literal `ConceptId`. No se edita a mano: `TerminologySchemaFitnessIT` lo compara con el catálogo sembrado por Flyway e imprime el contenido correcto si difiere.
- `docs/contracts/terminology/SHA256SUMS`: sumas en formato `sha256sum` de los tres artefactos, sobre bytes LF (`.gitattributes` fija `eol=lf` en `docs/contracts/**`). `TerminologyContractChecksumsTest` falla si una suma no coincide o falta un artefacto. Detecta desalineación o edición accidental, no autenticidad; para eso haría falta un commit o tag firmado.
- `info.version` del OpenAPI es el `contractVersion`. Pasó a `1.1.0` por los cambios aditivos de esta enmienda (dos `errorCode`, respuestas 400/500, patrones de texto plano).
- Todo cambio a un artefacto actualiza `SHA256SUMS` en el mismo PR.

**Contrato OpenAPI:** `docs/contracts/terminology/terminology.v1.openapi.yaml` (OpenAPI 3.1, autocontenido) es la fuente revisable de los dos endpoints. Las anotaciones de springdoc del controlador lo reflejan en Swagger UI, y `TerminologyOpenApiContractTest` falla si el código se desvía: rutas, `operationId`, parámetros, enums, códigos de respuesta, `errorCode` y campos de los DTOs. También verifica que el paquete del OpenAPI y el JSON Schema del BFF exijan los mismos campos.

**Errores:**

- Todos en RFC 9457 por `ApiProblemDetailsFactory`.
- **Enmienda 2026-12-04 (S5):** `detail` es un texto fijo por `errorCode`; nunca lleva SQL, nombres de clases ni stack. Cualquier falla no prevista responde `500` (`TERMINOLOGY_INTERNAL_ERROR`) con texto genérico, y la excepción solo va al log del servidor. El BFF propaga solo los `errorCode` conocidos y no muestra `traceId` en la UI.
- Nunca se responde `200` con un paquete parcial. Si la base falla en la primera carga, la respuesta es `5xx` y el BFF usa su última versión en caché (FT-10).

### D5. Caché en memoria del proceso, sin Redis

El catálogo completo tiene unos 15 conceptos y menos de 100 filas. Se carga en una instantánea inmutable en memoria y se recarga cada 60 s (`terminology.catalog.refresh-ms`):

- Cumple "una versión nueva cambia el ETag en todas las instancias en ≤ 60 s" (FDR-02) sin un salto de red por petición.
- Si una recarga falla, se conserva la instantánea anterior.
- La caché de verdad está fuera del backend: el BFF y el navegador, con `ETag`, `304` y `stale-while-revalidate`.

Redis se reconsidera solo si el catálogo crece a miles de variantes o si llega la edición en caliente.

### D6. Acceso público con límite alto

- `GET /api/v1/terminology` y `GET /api/v1/terminology/concepts/*` quedan en `permitAll`. No llevan datos personales ni del usuario.
- El límite es de 600 peticiones por minuto por IP (`security.terminology-rate-limit.*`, desactivable en pruebas). Como todas las peticiones salen de la IP del BFF, **en la práctica es un límite global para toda la app** (decisión del dueño, 2026-12-04). Por eso el BFF cachea con ETag y agrupa las peticiones simultáneas a la misma URL, para que un despliegue o un arranque en frío con varias instancias no lo agote. No hay lista blanca por IP ni por cabecera: la IP se toma de `X-Forwarded-For`, que se puede falsificar (ADR-0037). Si hiciera falta eximir al BFF, se haría con la credencial firmada de ADR-0038.
- **Región (decisión del dueño, 2026-12-04):** el BFF manda siempre `region=MX`. Así aplican los términos prohibidos de es-MX y las variantes MX, y cada contexto tiene una sola URL de caché. Derivar la región del perfil queda para cuando exista ese dato.
- No se agrega CORS: el navegador no llama a este endpoint.
- **Sin identidad (enmienda 2026-12-04, S3 y S6):** la respuesta no depende de quién pide. Las únicas cabeceras `Vary` son las de CORS; no hay `Vary` por `Authorization` ni cookie, así que el BFF puede cachear con `Cache-Control: public`. El BFF no reenvía el JWT ni cookies del usuario: el servicio no los necesita. Si la terminología deja de ser pública o se expone fuera de la red interna, el BFF usa la credencial firmada de servicio a servicio del ADR-0038; nunca una lista de IPs ni una llave estática en `.env`.
- Los logs no incluyen el contexto junto con datos del usuario (no los hay).

### D7. Lote inicial en `draft`

La migración siembra los 15 conceptos del glosario v0.1 tal como vienen, con sus variantes, prohibidos y pares no equivalentes. El cálculo de los 9 conceptos "en uso" sale de FDRS §6 y PRD §7.1. **Todos van en `DRAFT`**, porque FT-03 no está firmado por el PO.

Consecuencia: un concepto en `draft` no sale en el paquete ("la respuesta no incluye conceptos `draft`"). La versión inicial es `1.0.0` (major 1 = forma v1 del JSON).

**Firma del PO (2026-12-03):** el dueño aprobó los 9 conceptos "en uso": `fin.portfolio`, `fin.invested.cumulative`, `fin.costBasis.open`, `fin.method.averageCost`, `fin.pnl.unrealized`, `fin.pnl.realized`, `fin.pnl.allTime`, `fin.income.dividendsNet` y `fin.return.total`. La migración `V2026_12_03_02__terminology_approve_in_use.sql` los pasa a `APPROVED` con `conceptVersion` `1.0.0` y sube el paquete a `1.1.0` (minor = conceptos nuevos). Siguen en borrador `fin.cryptoWallet`, `fin.method.fifo`, `fin.income.stakingReward`, `fin.shares`, `fin.corporateAction.split` y `fin.fixedIncome.government`; cada aprobación futura es otra migración igual.

## Consequences

**A favor**
- Una sola fuente de términos, versionada y revisada en PR, con la aprobación del PO trazable en git.
- Agregar un país o un idioma es un cambio de datos (KR5).
- Las respuestas se pueden cachear con un ETag fuerte y son deterministas byte a byte.
- El backend queda listo para usar los mismos términos en correos y PDFs (P2).

**En contra / riesgos**
- Cambiar un término exige migración y deploy (aceptado en el MVP).
- Alguien puede olvidar insertar la fila de `bundle_release` al cambiar un término. Mitigación: el hash dentro del ETag cambia de todos modos. Revisar en PR.
- Los 6 conceptos en borrador no salen en el paquete: el frontend sigue usando sus catálogos para ellos hasta que se aprueben.

## Plan por fases

| Fase | Contenido | Estado |
|---|---|---|
| F1 | Módulo, esquema, seed `draft`, FDR-01/02/03/06, JSON Schema, pruebas | Implementada, sin commit |
| F2 | Migración de aprobación de los 9 conceptos firmados por el PO (FT-03) | Implementada, sin commit |
| F3 | FDR-04/05 (FT-04): `realizedPnl`/`unrealizedPnl` no nulos + `openCostBasis` en el resumen. Es del módulo `portfolio`, va aparte | Pendiente |
| F4 | P1: `investorLevel` en el perfil (FDR-07), metadato `_concepts` (FDR-08), evento `terminology.released` (FDR-09), export a Tolgee (FDR-10) | Pendiente |
