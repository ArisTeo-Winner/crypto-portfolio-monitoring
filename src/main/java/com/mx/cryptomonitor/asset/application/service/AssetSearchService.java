package com.mx.cryptomonitor.asset.application.service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.asset.application.dto.AssetCatalogDto;
import com.mx.cryptomonitor.asset.application.dto.response.AssetOptionResponse;
import com.mx.cryptomonitor.asset.application.dto.response.AssetSearchResponse;
import com.mx.cryptomonitor.asset.application.port.in.AssetCatalogQueryPort;
import com.mx.cryptomonitor.asset.application.port.out.CatalogStorePort;
import com.mx.cryptomonitor.asset.application.port.out.ListingSearchCachePort;
import com.mx.cryptomonitor.asset.application.port.out.ListingSearchPort;
import com.mx.cryptomonitor.asset.application.port.out.ListingSearchPort.ListingCandidate;
import com.mx.cryptomonitor.asset.domain.model.AssetCatalogEntity;
import com.mx.cryptomonitor.asset.domain.model.AssetType;
import com.mx.cryptomonitor.asset.domain.repository.AssetCatalogRepository;
import com.mx.cryptomonitor.shared.identity.ListingMarkets;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class AssetSearchService implements AssetCatalogQueryPort {

  private static final int DEFAULT_LIMIT = 10;
  private static final int MAX_LIMIT = 20;
  private static final Duration LISTING_SEARCH_TTL = Duration.ofHours(24);
  // Solo texto que puede ser un ticker o un nombre de empresa llega al proveedor.
  private static final Pattern REMOTE_QUERY =
      Pattern.compile("^[\\p{L}0-9][\\p{L}0-9 .&'\\-]{1,29}$");
  private static final Pattern TICKER = Pattern.compile("^[A-Z0-9][A-Z0-9.\\-]{0,19}$");
  private static final Set<String> STOCK_INSTRUMENTS =
      Set.of(
          "common stock",
          "preferred stock",
          "american depositary receipt",
          "depositary receipt",
          "global depositary receipt",
          "reit");
  private static final Map<String, String> COUNTRY_BY_COMPOSITE =
      Map.of(ListingMarkets.US, "US", ListingMarkets.MX, "MX", ListingMarkets.UK, "GB");

  private final CatalogStorePort redisService;
  private final AssetCatalogRepository assetCatalogRepository;
  private final ListingSearchPort listingSearch;
  private final ListingSearchCachePort listingSearchCache;

  /**
   * Catálogo local primero; después los listados de todas las bolsas que se pueden cotizar
   * (ADR-0041), así "BIMB" encuentra BIMBOA de la BMV en pesos aunque no esté en el catálogo. Un
   * listado del catálogo y uno remoto del mismo símbolo y país son el mismo renglón. Un bono o una
   * cripto del catálogo (TLT como bono, BTC) tapa cualquier listado remoto con su símbolo: el
   * catálogo ya decidió qué es ese símbolo. Una acción o ETF del catálogo sin bolsa ni moneda (la
   * fila que deja el ícono on-demand) no decide nada: la reemplazan los listados remotos de su
   * símbolo, que heredan su logo; sin ellos, el formulario no sabría que BIMBOA cotiza en la BMV.
   */
  public AssetSearchResponse search(String query, Integer limit) {
    String q = normalizeQuery(query);
    int lim = normalizeLimit(limit);
    String lower = q.toLowerCase(Locale.ROOT);

    List<AssetOptionResponse> options =
        new ArrayList<>(
            searchInRedis(lower).stream()
                .sorted(searchComparator(lower))
                .map(this::toResponse)
                .toList());
    Set<String> seen = new HashSet<>();
    Set<String> decidedWithoutCountry = new HashSet<>();
    Map<String, AssetOptionResponse> withoutListing = new HashMap<>();
    for (AssetOptionResponse option : options) {
      seen.add(listingKey(option));
      if (option.country() == null) {
        String symbol = option.symbol().toUpperCase(Locale.ROOT);
        if (isExchangeTraded(option.assetType())) {
          withoutListing.putIfAbsent(symbol, option);
        } else {
          decidedWithoutCountry.add(symbol);
        }
      }
    }
    Set<String> replaced = new HashSet<>();
    for (ListingCandidate listing : remoteListings(q)) {
      AssetOptionResponse option = toResponse(listing);
      String symbol = option.symbol().toUpperCase(Locale.ROOT);
      if (decidedWithoutCountry.contains(symbol) || !seen.add(listingKey(option))) {
        continue;
      }
      AssetOptionResponse cataloged = withoutListing.get(symbol);
      if (cataloged != null) {
        option = withCatalogLogo(option, cataloged.logoUrl());
        replaced.add(symbol);
      }
      options.add(option);
    }
    options.removeIf(
        option ->
            option.country() == null
                && isExchangeTraded(option.assetType())
                && replaced.contains(option.symbol().toUpperCase(Locale.ROOT)));

    List<AssetOptionResponse> items =
        options.stream()
            .sorted(Comparator.comparingInt(option -> matchRank(option, lower)))
            .limit(lim)
            .toList();
    return new AssetSearchResponse(items, items.size(), q);
  }

  @Override
  public Optional<String> findAssetIdBySymbol(String symbol) {
    return redisService.findEntry(symbol).map(AssetCatalogDto::symbol);
  }

  @Override
  public Optional<String> findNameBySymbol(String symbol) {
    return redisService.findEntry(symbol).map(AssetCatalogDto::name);
  }

  @Override
  public Optional<String> findCurrencyBySymbol(String symbol) {
    return redisService.findEntry(symbol).map(AssetCatalogDto::currency);
  }

  @Override
  public Map<String, String> findLogosBySymbols(Collection<String> symbols) {
    if (symbols == null || symbols.isEmpty()) {
      return Map.of();
    }
    Map<String, String> logos = new HashMap<>();
    for (String symbol : symbols) {
      if (symbol == null || symbol.isBlank()) {
        continue;
      }
      String upper = symbol.trim().toUpperCase(Locale.ROOT);
      if (logos.containsKey(upper)) {
        continue;
      }
      redisService
          .findEntry(upper)
          .map(AssetCatalogDto::logoUrl)
          .filter(url -> url != null && !url.isBlank())
          .ifPresent(url -> logos.put(upper, url));
    }
    return logos;
  }

  @Override
  public Map<String, AssetDisplay> findDisplayBySymbols(Collection<String> symbols) {
    if (symbols == null || symbols.isEmpty()) {
      return Map.of();
    }
    Map<String, AssetDisplay> display = new HashMap<>();
    for (String symbol : symbols) {
      if (symbol == null || symbol.isBlank()) {
        continue;
      }
      String upper = symbol.trim().toUpperCase(Locale.ROOT);
      if (display.containsKey(upper)) {
        continue;
      }
      redisService
          .findEntry(upper)
          .ifPresent(dto -> display.put(upper, new AssetDisplay(dto.name(), dto.logoUrl())));
    }
    return display;
  }

  // Se lee de la base y no de la caché de Redis: el estado lo cambia el detector de bajas
  // (ADR-0040 F1) y la entrada en caché no lo lleva. Es una sola consulta por llave primaria.
  @Override
  public Map<String, ListingStatus> findListingStatusBySymbols(Collection<String> symbols) {
    if (symbols == null || symbols.isEmpty()) {
      return Map.of();
    }
    List<String> keys =
        symbols.stream()
            .filter(s -> s != null && !s.isBlank())
            .map(s -> s.trim().toUpperCase(Locale.ROOT))
            .distinct()
            .toList();
    if (keys.isEmpty()) {
      return Map.of();
    }
    Map<String, ListingStatus> statuses = new HashMap<>();
    for (AssetCatalogEntity row : assetCatalogRepository.findAllById(keys)) {
      statuses.put(row.getSymbol(), new ListingStatus(row.getMarketStatus(), row.getDelistedOn()));
    }
    return statuses;
  }

  public List<AssetOptionResponse> getPopular(String assetType) {
    String key = "catalog:top10:" + assetType.toLowerCase(Locale.ROOT);
    return redisService.getTopSymbols(key, 10).stream()
        .map(symbol -> redisService.findEntry(symbol))
        .filter(Optional::isPresent)
        .map(Optional::get)
        .map(this::toResponse)
        .toList();
  }

  public List<AssetOptionResponse> listByType(String type, int limit) {
    if (type == null) {
      return assetCatalogRepository.findAll(PageRequest.of(0, limit, Sort.by("symbol"))).stream()
          .map(this::toDto)
          .map(this::toResponse)
          .toList();
    }

    String normalizedType = AssetType.fromString(type).name();
    String rankingKey = "catalog:search:" + normalizedType.toLowerCase(Locale.ROOT);

    List<AssetCatalogDto> entries =
        redisService.getTopSymbols(rankingKey, limit).stream()
            .map(redisService::findEntry)
            .filter(Optional::isPresent)
            .map(Optional::get)
            .toList();

    if (entries.isEmpty()) {
      entries =
          assetCatalogRepository.findByAssetType(normalizedType).stream()
              .limit(limit)
              .map(this::toDto)
              .toList();
    }

    return entries.stream().map(this::toResponse).toList();
  }

  private AssetCatalogDto toDto(AssetCatalogEntity entity) {
    return new AssetCatalogDto(
        entity.getSymbol(),
        entity.getName(),
        entity.getAssetType(),
        entity.getLogoUrl(),
        entity.getExchange(),
        entity.getCurrency(),
        entity.getMarketCap());
  }

  private List<AssetCatalogDto> searchInRedis(String lower) {
    List<String> rankingKeys =
        List.of(
            "catalog:search:stock",
            "catalog:search:etf",
            "catalog:search:crypto",
            "catalog:search:government_bond");
    List<AssetCatalogDto> results = new ArrayList<>();
    for (String key : rankingKeys) {
      redisService.getTopSymbols(key, 50).stream()
          .map(symbol -> redisService.findEntry(symbol))
          .filter(Optional::isPresent)
          .map(Optional::get)
          .filter(dto -> matches(dto, lower))
          .forEach(results::add);
    }
    return results;
  }

  // Una falla del proveedor no se guarda: la siguiente búsqueda lo vuelve a intentar.
  private List<ListingCandidate> remoteListings(String query) {
    if (!REMOTE_QUERY.matcher(query).matches()) {
      return List.of();
    }
    String key = query.toUpperCase(Locale.ROOT);
    Optional<List<ListingCandidate>> cached = listingSearchCache.find(key);
    if (cached.isPresent()) {
      return cached.get();
    }
    Optional<List<ListingCandidate>> found = listingSearch.search(key);
    if (found.isEmpty()) {
      log.debug("Busqueda de listados sin respuesta del proveedor; solo catalogo local.");
      return List.of();
    }
    List<ListingCandidate> priceable = found.get().stream().filter(this::isPriceable).toList();
    listingSearchCache.save(key, priceable, LISTING_SEARCH_TTL);
    return priceable;
  }

  // Solo bolsas que sabemos cotizar (EUA con OTC, BMV y Londres) y tipos que registramos: un
  // listado de Fráncfort en euros se podría elegir, pero después no tendría precio.
  private boolean isPriceable(ListingCandidate listing) {
    return listing.symbol() != null
        && TICKER.matcher(listing.symbol()).matches()
        && ListingMarkets.compositeCodeOfMic(listing.mic()).isPresent()
        && assetTypeOf(listing.instrumentType()).isPresent();
  }

  private static Optional<String> assetTypeOf(String instrumentType) {
    String type = instrumentType == null ? "" : instrumentType.trim().toLowerCase(Locale.ROOT);
    if ("etf".equals(type)) {
      return Optional.of(AssetType.ETF.name());
    }
    return STOCK_INSTRUMENTS.contains(type)
        ? Optional.of(AssetType.STOCK.name())
        : Optional.empty();
  }

  private static boolean isExchangeTraded(String assetType) {
    return AssetType.STOCK.name().equals(assetType) || AssetType.ETF.name().equals(assetType);
  }

  private static AssetOptionResponse withCatalogLogo(AssetOptionResponse listing, String logoUrl) {
    if (listing.logoUrl() != null || logoUrl == null || logoUrl.isBlank()) {
      return listing;
    }
    return new AssetOptionResponse(
        listing.assetId(),
        listing.symbol(),
        listing.name(),
        listing.assetType(),
        logoUrl,
        listing.supportedForTransactions(),
        listing.exchange(),
        listing.mic(),
        listing.country(),
        listing.currency());
  }

  private static String listingKey(AssetOptionResponse option) {
    return option.symbol().toUpperCase(Locale.ROOT)
        + "|"
        + (option.country() == null ? "" : option.country());
  }

  private static int matchRank(AssetOptionResponse option, String lower) {
    String symbol = option.symbol().toLowerCase(Locale.ROOT);
    if (symbol.equals(lower)) {
      return 0;
    }
    return symbol.startsWith(lower) ? 1 : 2;
  }

  private boolean matches(AssetCatalogDto dto, String lower) {
    String name = dto.name() == null ? "" : dto.name().toLowerCase(Locale.ROOT);
    return dto.symbol().toLowerCase(Locale.ROOT).contains(lower) || name.contains(lower);
  }

  private Comparator<AssetCatalogDto> searchComparator(String lower) {
    return Comparator.comparing((AssetCatalogDto d) -> !d.symbol().equalsIgnoreCase(lower))
        .thenComparing((AssetCatalogDto d) -> !lower.equalsIgnoreCase(d.name()))
        .thenComparing(AssetCatalogDto::symbol);
  }

  private AssetOptionResponse toResponse(AssetCatalogDto dto) {
    boolean exchangeTraded = "STOCK".equals(dto.assetType()) || "ETF".equals(dto.assetType());
    String exchange = blankToNull(dto.exchange());
    String currency = blankToNull(dto.currency());
    String composite =
        exchangeTraded ? ListingMarkets.compositeCode(exchange, currency).orElse(null) : null;
    String mic = exchangeTraded ? ListingMarkets.mic(exchange, currency).orElse(null) : null;
    return new AssetOptionResponse(
        dto.symbol().toLowerCase(Locale.ROOT),
        dto.symbol(),
        dto.name(),
        dto.assetType(),
        dto.logoUrl(),
        !"INDEX".equals(dto.assetType()) && !"FOREX".equals(dto.assetType()),
        exchange,
        mic,
        composite == null ? null : COUNTRY_BY_COMPOSITE.get(composite),
        currency);
  }

  // El MIC de segmento (XNGS) se entrega como la bolsa (XNAS), igual que los del catálogo.
  private AssetOptionResponse toResponse(ListingCandidate listing) {
    String rawMic = listing.mic().trim().toUpperCase(Locale.ROOT);
    String currency = normalizeCurrency(listing.currency());
    String mic = ListingMarkets.mic(rawMic, currency).orElse(rawMic);
    String composite = ListingMarkets.compositeCodeOfMic(mic).orElseThrow();
    return new AssetOptionResponse(
        listing.symbol().toLowerCase(Locale.ROOT) + ":" + mic.toLowerCase(Locale.ROOT),
        listing.symbol(),
        listing.name(),
        assetTypeOf(listing.instrumentType()).orElseThrow(),
        null,
        true,
        blankToNull(listing.exchange()),
        mic,
        COUNTRY_BY_COMPOSITE.get(composite),
        currency);
  }

  private static String normalizeCurrency(String currency) {
    String value = blankToNull(currency);
    if (value == null) {
      return null;
    }
    return "GBp".equals(value) ? "GBX" : value.toUpperCase(Locale.ROOT);
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value.trim();
  }

  private String normalizeQuery(String query) {
    if (query == null || query.trim().isEmpty())
      throw new IllegalArgumentException("Query parameter q is required.");
    return query.trim();
  }

  private int normalizeLimit(Integer limit) {
    if (limit == null) return DEFAULT_LIMIT;
    if (limit < 1 || limit > MAX_LIMIT)
      throw new IllegalArgumentException("Query parameter limit must be between 1 and 20.");
    return limit;
  }
}
