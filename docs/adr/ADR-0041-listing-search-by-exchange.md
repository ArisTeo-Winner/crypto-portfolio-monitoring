# ADR-0041: Búsqueda de activos por listado (bolsa + moneda) y precio de la BMV

**Status:** Accepted (implementado, sin commit)
**Date:** 2026-11-21
**Deciders:** Aristeo Ortiz (dueño del producto y del backend)
**Relacionados:** ADR-0040 (identidad del valor: FIGI + MIC + moneda; F3 ruteo de precio por bolsa), ADR-0032 (moneda funcional / doble conversión MXN), ADR-0035 (memoria de símbolos desconocidos)

## Context

En el formulario de registro, buscar "BIMBOA" no encontraba nada:

- `/api/v1/assets/search` solo buscaba en el catálogo local (~40 activos: el screener de FMP filtra `NASDAQ,NYSE` y market cap > 100 B). La búsqueda bajo demanda (`lookupOnDemand`) pedía `fetchTopStocks(1)`, es decir, la acción más grande, así que casi nunca coincidía.
- El respaldo del frontend (`GET /marketdata/stock?symbol=`) solo conoce la cadena de EUA. BIMBOA respondía 400 y quedaba 24 h en la memoria de símbolos desconocidos.
- La respuesta del selector no traía bolsa ni moneda. El frontend deducía la moneda por un `*` al final del símbolo, así que BIMBOA, que se cotiza en pesos, se habría registrado como USD.

Google Finance resuelve esto por **listado**: al escribir "BIMB" muestra `BIMBOA · Grupo Bimbo · BMV (MX)` en pesos y `BMBOY` de OTC en dólares. El usuario copia el ticker de su broker, y la misma empresa tiene otro ticker en cada bolsa.

### Verificación en vivo (2026-11-21, consulta "BIMB")

| Proveedor | Resultado |
|---|---|
| TwelveData `/symbol_search` | BIMBOA·XMEX·MXN, BMBOY·PINX·USD, GRBMF·PINX·USD, 4GM·XFRA·EUR… con MIC, país y moneda. **Público: responde sin API key** |
| EODHD `/api/search` | Igual de completo (con ISIN), pero el plan gratuito da 20 llamadas al día |
| FMP `/stable/search-symbol` | `BIMBOA.MX` en MXN; sin MIC y con pocos resultados |
| Finnhub `/search` | Sin moneda ni MIC |
| DataBursatil `/v2/cotizaciones` | `BIMBOA` → 71.78 MXN. `BIMBOA*` → 400. Las emisoras de serie única van con `*` (`WALMEX*`). Pidiendo las dos formas juntas (`WALMEX,WALMEX*`) responde solo la que existe |
| TwelveData `/quote` en XMEX | Requiere plan Pro |

## Decision

1. **Búsqueda por listado.** `AssetSearchService` busca primero en el catálogo local y después completa con TwelveData `/symbol_search` (`ListingSearchPort`), llamado **sin API key**. Así la búsqueda, que se dispara mientras el usuario escribe, no gasta la cuota de la llave (8 consultas por minuto) que usa la cadena de históricos.
   - Solo se muestran **bolsas con precio**: los MIC que conoce `ListingMarkets` (EUA, que ahora incluye OTC `PINX`; BMV `XMEX`; Londres `XLON`) y tipos registrables (acción, ADR, REIT, ETF). Fráncfort en euros, fondos mutuos y similares quedan fuera.
   - Los resultados del proveedor, ya filtrados, se guardan en Redis 24 h por texto buscado (`catalog:listing-search:{TEXTO}`). Una falla del proveedor no se guarda y la búsqueda queda en el catálogo local.
   - Para eliminar duplicados se usa símbolo + país: el NVDA del catálogo tapa al NVDA·XNAS remoto, pero NVDA·XMEX (SIC en pesos) sale aparte. Un renglón del catálogo sin bolsa (TLT como bono, BTC) tapa cualquier listado remoto con su símbolo.
   - Orden: primero el símbolo exacto, después los que empiezan con el texto, al final el resto (coincidencia por nombre).
   - Solo llega al proveedor texto de 2 a 30 caracteres con forma de ticker o de nombre.
   - Reemplaza al `lookupOnDemand` roto.
2. **El contrato del selector** (`AssetOptionResponse`) agrega `exchange`, `mic`, `country` y `currency`. Para un listado remoto, `assetId` es `simbolo:mic` (`bimboa:xmex`); para el catálogo no cambia.
3. **Precio de la BMV.** `BmvListingQuoteProvider` (DataBursatil, pide `T` y `T*` en una sola llamada) cotiza `XMEX` en MXN, con EODHD `.MX` de respaldo. `GET /marketdata/stock?symbol=BIMBOA&mic=XMEX` pasa de 404 a 200 con `X-Quote-Currency: MXN`.
4. **XMEX es de "solo cotización"** (`marketdata.listing.quote-only-mics=XMEX`) y **no** entra a `routed-mics`. `ListingQuotePort.routes("XMEX")` sigue siendo false. Rutearla en la valuación congelaría todas las posiciones compradas en pesos (SIC incluido: MELI, GOOGL), porque llevan MIC XMEX y `CurrentAssetPriceResolver` deja sin precio a las bolsas ruteadas hasta tener su tipo de cambio. La valuación en MXN se decide en ADR-0032.

## Options Considered

| Opción | Por qué no |
|---|---|
| EODHD search | Trae ISIN y cierre anterior, pero 20 llamadas al día no alcanzan para una búsqueda que se dispara al teclear |
| FMP search | Sin MIC, pocos resultados (no trae BMBOY) |
| Ampliar el screener del catálogo a BMV/OTC | Catálogo semanal de miles de emisoras; no resuelve que el mismo ticker exista en varias bolsas |
| Mostrar todas las bolsas, marcadas | El usuario elegiría listados que después no tienen precio |
| Rutear XMEX también en la valuación | Congela las posiciones del SIC (ver punto 4) |

## Consequences

- El frontend puede tomar la moneda de la operación del listado (BIMBOA → MXN, BMBOY → USD) y pedir el precio con `mic`.
- Dependencia de un endpoint público de TwelveData. `TwelveDataListingSearchCredentialsIT` avisa si empieza a exigir llave. Mientras tanto, la búsqueda degrada sola al catálogo local.
- `ListingMarkets` reconoce OTC (`OTC`/`OTCMKTS` → `PINX`, EUA). Una operación con bolsa "OTC" en USD ahora resuelve MIC `PINX` en lugar de quedarse sin MIC.
- **Sin cambio en la valuación:** una posición de BIMBOA se sigue valuando con la cadena de EUA (sin precio), hasta ADR-0032.
- En tests, `asset.listing-search.enabled=false`: ningún IT sale a la red.

## Pendiente

- [ ] Frontend: mostrar `exchange (country)` y `currency` en el selector; moneda por defecto = `currency` del listado; mandar `mic` al pedir precio. Se le notifica cuando el usuario apruebe.
- [x] `HybridQuoteService.toBmvSymbol` siempre agregaba `*` y rompía las emisoras con serie (`BIMBOA*` → 400). Afectaba el refresco de símbolos MXN cada 5 min y el yield de `/market/dividends/{sym}/growth` en MXN. Corregido (2026-11-21) con `BmvSeries`: pide `T,T*` y se queda con la que responda, lotes de 25 emisoras (50 series por petición), y un lote rechazado ya no detiene a los demás. El proveedor de XMEX usa la misma regla.
- [x] TwelveData entrega NASDAQ con el MIC de segmento `XNGS` (AAPL, AMZN, MELI, SOFI), no `XNAS`. `ListingMarkets` no lo conocía y la búsqueda habría descartado toda acción de NASDAQ fuera del catálogo. Corregido: `XNGS`/`XNMS`/`XNCM` son EUA y se entregan como `XNAS`.
- [x] Las posiciones del SIC están registradas con el ticker de EUA (`MELI`), pero en la BMV MercadoLibre es `MELIN`: el comprobante de GBM dice "Emisora MELI N" (emisora MELI, serie N). DataBursatil no conoce `MELI` ni `MELI*`, así que el refresco MXN nunca tuvo precio de MELI. Corregido (2026-11-21):
  - **Refresco en pesos:** `HybridQuoteService` pide a DataBursatil el ticker local que la identidad de listados (ADR-0040 F2) ya guarda en `security_listing.local_ticker` (`MELI` → `MELIN`, `NVDA` → `NVDA*`), vía `ListingIdentityQueryPort.findLocalTickers`. Sin ticker local, sigue con las dos formas de `BmvSeries`. El snapshot se guarda con el símbolo de la posición (`MELI`).
  - **Importadores GBM** (comprobante y estado de cuenta): antes registraban el campo "Emisora" tal cual, con espacio (`MELI N`, `FMTY 14`), lo que creaba una posición aparte que nadie sabía cotizar. Ahora `GbmIssuer` separa emisora y serie, y `BmvIssueQueryPort` decide el símbolo:
    - serie `*` → la emisora (`NVDA`, `WALMEX`);
    - otra serie → el ticker de EUA si la clase de acción cotiza en EUA con ese mismo ticker (`MELIN` → `MELI`); si no, la clave completa (`FMTY14`, `BIMBOA`, `AMXB`, cuyos listados en EUA son OTC con otro ticker: `FMTYF`, `GRBMF`, `AMXOF`). Verificado en vivo contra OpenFIGI.
    - Consulta primero `security_listing` y recuerda la respuesta. Si OpenFIGI falla o está apagado (`listing-identity.enabled=false`, como en tests), usa la clave completa.
    - La llave de idempotencia del comprobante sigue tomando el texto original, así que no cambia.
  - **Compras ya registradas como `MELI` en pesos:** no hace falta tocar datos. Al aplicar las migraciones de ADR-0040, el respaldo de arranque (`listing-identity.backfill-on-startup`) pide la identidad de las operaciones sin sellar, y OpenFIGI resuelve `MELI`/MM con ticker local `MELIN`.
  - **Endpoint de cotización:** `ListingQuoteService` traduce el ticker al de la bolsa antes de consultar (`LocalTickerPort`, respaldado por `ListingIdentityQueryPort.findLocalTickers`). Así `GET /marketdata/stock?symbol=MELI&mic=XMEX` se cotiza como `MELIN` y comparte registro con `symbol=MELIN` (`marketdata:quote:last:XMEX:MELIN`). En bolsas de EUA nunca se traduce. Aplica a toda la cadena de la bolsa, incluido el respaldo EODHD (`MELIN.MX`).
- [ ] Valuación de posiciones BMV/SIC en MXN (ADR-0032).
