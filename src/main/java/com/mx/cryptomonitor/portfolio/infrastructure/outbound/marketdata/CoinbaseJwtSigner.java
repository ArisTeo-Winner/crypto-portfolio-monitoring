package com.mx.cryptomonitor.portfolio.infrastructure.outbound.marketdata;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

import org.bouncycastle.asn1.pkcs.PrivateKeyInfo;
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters;
import org.bouncycastle.openssl.PEMKeyPair;
import org.bouncycastle.openssl.PEMParser;
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Firma el JWT efímero que exige Coinbase Advanced Trade (CDP) en cada petición REST (ADR-0023). El
 * token dura 120 s y queda ligado a método + host + ruta vía el claim {@code uri}, así que se firma
 * por petición (no se almacena ni se cachea).
 *
 * <p>Acepta los dos tipos de llave que emite el portal de CDP:
 *
 * <ul>
 *   <li><b>ECDSA</b> (P-256) en PEM SEC1 ({@code BEGIN EC PRIVATE KEY}) o PKCS#8 → {@code ES256}.
 *   <li><b>Ed25519</b>, el formato por defecto de las llaves nuevas: base64 de 64 bytes sin
 *       cabecera PEM (32 de semilla + 32 de llave pública), o PKCS#8 → {@code EdDSA}.
 * </ul>
 *
 * <p>JJWT 0.11.5 no implementa EdDSA y subirlo arrastraría a la autenticación del módulo user, así
 * que la ruta Ed25519 arma el JWS compacto con el {@code Signature("Ed25519")} nativo de Java 21.
 *
 * <p>La llave ({@code key-name} = id, {@code private-key}) se lee por configuración ({@code
 * external.providers.coinbase.cdp.*}), nunca hardcodeada ni escrita en logs; se parsea una sola vez
 * al construir. Si la credencial falta o es inválida, {@link #isConfigured()} devuelve {@code
 * false} y el adapter de Coinbase se salta (la cadena cae al siguiente proveedor).
 */
@Component
@Slf4j
public class CoinbaseJwtSigner {

  private static final String HOST = "api.coinbase.com";
  private static final String ISSUER = "cdp";
  private static final long TOKEN_TTL_SECONDS = 120L;

  private static final int ED25519_SEED_LENGTH = 32;
  private static final int ED25519_SEED_AND_PUBLIC_LENGTH = 64;
  // Prefijo DER de un PrivateKeyInfo PKCS#8 de Ed25519 (OID 1.3.101.112) al que se concatena la
  // semilla de 32 bytes (RFC 8410).
  private static final byte[] ED25519_PKCS8_PREFIX =
      HexFormat.of().parseHex("302e020100300506032b657004220420");

  private static final ObjectMapper JSON = JsonMapper.builder().build();
  private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();

  private final String keyName;
  private final PrivateKey privateKey;
  private final boolean eddsa;
  private final SecureRandom secureRandom = new SecureRandom();
  private final Clock clock;

  @Autowired
  public CoinbaseJwtSigner(
      @Value("${external.providers.coinbase.cdp.key-name:}") String keyName,
      @Value("${external.providers.coinbase.cdp.private-key:}") String privateKey,
      Clock clock) {
    this(keyName, parsePrivateKeyOrNull(privateKey), clock);
  }

  public CoinbaseJwtSigner(String keyName, PrivateKey privateKey, Clock clock) {
    this.keyName = keyName == null ? "" : keyName.trim();
    this.privateKey = privateKey;
    this.eddsa = privateKey != null && !(privateKey instanceof ECKey);
    this.clock = clock;
  }

  public boolean isConfigured() {
    return privateKey != null && StringUtils.hasText(keyName);
  }

  public String sign(String method, String requestPath) {
    Instant now = Instant.now(clock);
    String uri = method + " " + HOST + requestPath;
    String nonce = nonce();
    if (eddsa) {
      return signEdDsa(now, uri, nonce);
    }
    return Jwts.builder()
        .setHeaderParam("kid", keyName)
        .setHeaderParam("nonce", nonce)
        .setHeaderParam("typ", "JWT")
        .setIssuer(ISSUER)
        .setSubject(keyName)
        .setNotBefore(Date.from(now))
        .setExpiration(Date.from(now.plusSeconds(TOKEN_TTL_SECONDS)))
        .claim("uri", uri)
        .signWith(privateKey, SignatureAlgorithm.ES256)
        .compact();
  }

  private String signEdDsa(Instant now, String uri, String nonce) {
    Map<String, Object> header = new LinkedHashMap<>();
    header.put("alg", "EdDSA");
    header.put("kid", keyName);
    header.put("nonce", nonce);
    header.put("typ", "JWT");

    Map<String, Object> claims = new LinkedHashMap<>();
    claims.put("iss", ISSUER);
    claims.put("sub", keyName);
    claims.put("nbf", now.getEpochSecond());
    claims.put("exp", now.plusSeconds(TOKEN_TTL_SECONDS).getEpochSecond());
    claims.put("uri", uri);

    String signingInput =
        BASE64_URL.encodeToString(JSON.writeValueAsBytes(header))
            + "."
            + BASE64_URL.encodeToString(JSON.writeValueAsBytes(claims));
    try {
      Signature signature = Signature.getInstance("Ed25519");
      signature.initSign(privateKey);
      signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
      return signingInput + "." + BASE64_URL.encodeToString(signature.sign());
    } catch (GeneralSecurityException ex) {
      throw new IllegalStateException("No se pudo firmar el JWT EdDSA de Coinbase", ex);
    }
  }

  private String nonce() {
    byte[] bytes = new byte[16];
    secureRandom.nextBytes(bytes);
    return HexFormat.of().formatHex(bytes);
  }

  // Una credencial opcional mal formada no debe impedir que arranque la aplicación: Coinbase queda
  // desactivado y la cadena cae al siguiente proveedor. El log no incluye material de la llave.
  private static PrivateKey parsePrivateKeyOrNull(String rawKey) {
    try {
      PrivateKey key = parsePrivateKey(rawKey);
      if (key != null) {
        log.info(
            "Llave CDP de Coinbase cargada ({})", key instanceof ECKey ? "ES256" : "EdDSA/Ed25519");
      }
      return key;
    } catch (RuntimeException ex) {
      log.warn(
          "Llave CDP de Coinbase inutilizable ({}); Coinbase queda desactivado y se usa el"
              + " siguiente proveedor. Formatos aceptados: PEM ECDSA ('BEGIN EC PRIVATE KEY'),"
              + " PKCS#8 ('BEGIN PRIVATE KEY') o Ed25519 en base64 (64 bytes).",
          ex.getMessage());
      return null;
    }
  }

  // Mensajes de error genéricos: nunca se expone material de la llave.
  private static PrivateKey parsePrivateKey(String rawKey) {
    if (!StringUtils.hasText(rawKey)) {
      return null;
    }
    String trimmed = rawKey.trim();
    if (trimmed.contains("-----BEGIN")) {
      return parsePem(trimmed);
    }
    return parseRawEd25519(trimmed);
  }

  // El PEM puede venir con saltos de línea reales o escapados ("\n") según cómo lo inyecte el
  // entorno; se normaliza antes de parsear. PKCS#8 puede traer EC o Ed25519.
  private static PrivateKey parsePem(String pem) {
    String normalized = pem.replace("\\n", "\n");
    try (PEMParser parser = new PEMParser(new StringReader(normalized))) {
      Object parsed = parser.readObject();
      JcaPEMKeyConverter converter = new JcaPEMKeyConverter();
      PrivateKey key;
      if (parsed instanceof PEMKeyPair pemKeyPair) {
        key = converter.getKeyPair(pemKeyPair).getPrivate();
      } else if (parsed instanceof PrivateKeyInfo privateKeyInfo) {
        key = converter.getPrivateKey(privateKeyInfo);
      } else {
        throw new IllegalStateException("formato PEM no soportado");
      }
      if (key instanceof ECKey) {
        return key;
      }
      if ("EdDSA".equalsIgnoreCase(key.getAlgorithm())
          || "Ed25519".equalsIgnoreCase(key.getAlgorithm())) {
        return toJdkEd25519(key.getEncoded());
      }
      throw new IllegalStateException("algoritmo de llave no soportado: " + key.getAlgorithm());
    } catch (IOException ex) {
      throw new IllegalStateException("PEM ilegible", ex);
    }
  }

  // Formato por defecto de CDP: base64 de semilla (32 bytes) + llave pública (32 bytes). Se valida
  // que la mitad pública corresponda a la semilla para detectar una llave truncada, corrupta o con
  // las mitades invertidas antes del primer 401 de Coinbase.
  private static PrivateKey parseRawEd25519(String base64) {
    byte[] raw;
    try {
      raw = Base64.getDecoder().decode(base64.replaceAll("\\s+", ""));
    } catch (IllegalArgumentException ex) {
      throw new IllegalStateException("no es PEM ni base64 valido");
    }
    if (raw.length != ED25519_SEED_LENGTH && raw.length != ED25519_SEED_AND_PUBLIC_LENGTH) {
      throw new IllegalStateException(
          "base64 de " + raw.length + " bytes; Ed25519 espera 32 o 64 bytes");
    }
    byte[] seed = Arrays.copyOfRange(raw, 0, ED25519_SEED_LENGTH);
    if (raw.length == ED25519_SEED_AND_PUBLIC_LENGTH) {
      byte[] declaredPublic =
          Arrays.copyOfRange(raw, ED25519_SEED_LENGTH, ED25519_SEED_AND_PUBLIC_LENGTH);
      byte[] derivedPublic =
          new Ed25519PrivateKeyParameters(seed, 0).generatePublicKey().getEncoded();
      if (!MessageDigest.isEqual(declaredPublic, derivedPublic)) {
        throw new IllegalStateException(
            "la mitad publica de la llave Ed25519 no corresponde a su semilla");
      }
    }
    byte[] pkcs8 = new byte[ED25519_PKCS8_PREFIX.length + ED25519_SEED_LENGTH];
    System.arraycopy(ED25519_PKCS8_PREFIX, 0, pkcs8, 0, ED25519_PKCS8_PREFIX.length);
    System.arraycopy(seed, 0, pkcs8, ED25519_PKCS8_PREFIX.length, ED25519_SEED_LENGTH);
    return toJdkEd25519(pkcs8);
  }

  // Se reimporta con el proveedor del JDK para que Signature("Ed25519") acepte la llave aunque el
  // conversor de BouncyCastle la haya entregado con otra implementación.
  private static PrivateKey toJdkEd25519(byte[] pkcs8) {
    try {
      return KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
    } catch (GeneralSecurityException ex) {
      throw new IllegalStateException("llave Ed25519 invalida", ex);
    }
  }
}
