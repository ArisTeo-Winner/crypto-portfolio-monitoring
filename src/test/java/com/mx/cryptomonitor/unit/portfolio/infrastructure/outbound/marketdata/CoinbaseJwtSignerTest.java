package com.mx.cryptomonitor.unit.portfolio.infrastructure.outbound.marketdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.time.Clock;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.portfolio.infrastructure.outbound.marketdata.CoinbaseJwtSigner;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

class CoinbaseJwtSignerTest {

  private static final String KEY_NAME = "organizations/org-x/apiKeys/key-y";
  // Las llaves CDP Ed25519 se identifican con un UUID, no con la ruta organizations/.../apiKeys.
  private static final String UUID_KEY_NAME = "3f2b8c1e-0000-4000-8000-000000000000";
  private static final String PATH = "/api/v3/brokerage/products/BTC-USD/candles";

  @Test
  void signsParseablePathBoundEs256Token() throws Exception {
    KeyPair keyPair = generateEcKeyPair();
    CoinbaseJwtSigner signer =
        new CoinbaseJwtSigner(KEY_NAME, toPkcs8Pem(keyPair), Clock.systemUTC());

    assertThat(signer.isConfigured()).isTrue();

    String token = signer.sign("GET", PATH);

    Jws<Claims> jws =
        Jwts.parserBuilder().setSigningKey(keyPair.getPublic()).build().parseClaimsJws(token);
    assertThat(jws.getBody().getIssuer()).isEqualTo("cdp");
    assertThat(jws.getBody().getSubject()).isEqualTo(KEY_NAME);
    assertThat(jws.getBody().get("uri"))
        .isEqualTo("GET api.coinbase.com/api/v3/brokerage/products/BTC-USD/candles");
    assertThat(jws.getBody().getExpiration()).isAfter(jws.getBody().getNotBefore());
    assertThat(jws.getHeader().get("kid")).isEqualTo(KEY_NAME);
    assertThat(jws.getHeader().get("nonce")).isNotNull();
  }

  @Test
  void uriClaimBindsToMethodAndPath() throws Exception {
    KeyPair keyPair = generateEcKeyPair();
    CoinbaseJwtSigner signer =
        new CoinbaseJwtSigner(KEY_NAME, toPkcs8Pem(keyPair), Clock.systemUTC());

    String token = signer.sign("GET", "/api/v3/brokerage/products/ETH-USD/candles");

    Jws<Claims> jws =
        Jwts.parserBuilder().setSigningKey(keyPair.getPublic()).build().parseClaimsJws(token);
    assertThat(jws.getBody().get("uri"))
        .isEqualTo("GET api.coinbase.com/api/v3/brokerage/products/ETH-USD/candles");
  }

  @Test
  void blankCredentialIsNotConfigured() {
    assertThat(new CoinbaseJwtSigner("", "", Clock.systemUTC()).isConfigured()).isFalse();
    assertThat(new CoinbaseJwtSigner(KEY_NAME, "", Clock.systemUTC()).isConfigured()).isFalse();
  }

  @Test
  void signsVerifiableEdDsaTokenWithCdpDefaultBase64Key() throws Exception {
    // Formato por defecto de las llaves CDP nuevas: base64 de semilla (32) + publica (32).
    KeyPair keyPair = generateEd25519KeyPair();
    String cdpKey =
        Base64.getEncoder().encodeToString(concat(seedOf(keyPair), rawPublicOf(keyPair)));

    CoinbaseJwtSigner signer = new CoinbaseJwtSigner(UUID_KEY_NAME, cdpKey, Clock.systemUTC());

    assertThat(signer.isConfigured()).isTrue();
    assertEdDsaToken(signer.sign("GET", PATH), keyPair, UUID_KEY_NAME);
  }

  @Test
  void acceptsSeedOnlyEd25519Key() throws Exception {
    KeyPair keyPair = generateEd25519KeyPair();
    String seedOnly = Base64.getEncoder().encodeToString(seedOf(keyPair));

    CoinbaseJwtSigner signer = new CoinbaseJwtSigner(UUID_KEY_NAME, seedOnly, Clock.systemUTC());

    assertThat(signer.isConfigured()).isTrue();
    assertEdDsaToken(signer.sign("GET", PATH), keyPair, UUID_KEY_NAME);
  }

  @Test
  void acceptsEd25519Pkcs8Pem() throws Exception {
    KeyPair keyPair = generateEd25519KeyPair();

    CoinbaseJwtSigner signer =
        new CoinbaseJwtSigner(UUID_KEY_NAME, toPkcs8Pem(keyPair), Clock.systemUTC());

    assertThat(signer.isConfigured()).isTrue();
    assertEdDsaToken(signer.sign("GET", PATH), keyPair, UUID_KEY_NAME);
  }

  @Test
  void ed25519KeyWhosePublicHalfDoesNotMatchItsSeedIsNotConfigured() throws Exception {
    // Llave truncada, corrupta o con mitades de otra llave: se detecta al arrancar, no con un 401.
    KeyPair keyPair = generateEd25519KeyPair();
    KeyPair other = generateEd25519KeyPair();
    String mismatched =
        Base64.getEncoder().encodeToString(concat(seedOf(keyPair), rawPublicOf(other)));

    assertThat(new CoinbaseJwtSigner(UUID_KEY_NAME, mismatched, Clock.systemUTC()).isConfigured())
        .isFalse();
    assertThat(
            new CoinbaseJwtSigner(
                    UUID_KEY_NAME,
                    Base64.getEncoder().encodeToString(new byte[48]),
                    Clock.systemUTC())
                .isConfigured())
        .isFalse();
  }

  @Test
  void malformedPemIsNotConfiguredInsteadOfFailingStartup() {
    String quotedPem =
        "\"-----BEGIN EC PRIVATE KEY-----\nnot-a-key\n-----END EC PRIVATE KEY-----\"";

    assertThat(new CoinbaseJwtSigner(KEY_NAME, quotedPem, Clock.systemUTC()).isConfigured())
        .isFalse();
    assertThat(new CoinbaseJwtSigner(KEY_NAME, "garbage", Clock.systemUTC()).isConfigured())
        .isFalse();
  }

  private static KeyPair generateEcKeyPair() throws Exception {
    KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
    generator.initialize(new ECGenParameterSpec("secp256r1"));
    return generator.generateKeyPair();
  }

  private static void assertEdDsaToken(String token, KeyPair keyPair, String keyName)
      throws Exception {
    String[] parts = token.split("\\.");
    assertThat(parts).hasSize(3);

    Signature verifier = Signature.getInstance("Ed25519");
    verifier.initVerify(keyPair.getPublic());
    verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
    assertThat(verifier.verify(Base64.getUrlDecoder().decode(parts[2])))
        .as("la firma EdDSA debe verificar con la llave publica")
        .isTrue();

    Map<String, Object> header = decodeSegment(parts[0]);
    Map<String, Object> claims = decodeSegment(parts[1]);
    assertThat(header)
        .containsEntry("alg", "EdDSA")
        .containsEntry("kid", keyName)
        .containsEntry("typ", "JWT")
        .containsKey("nonce");
    assertThat(claims)
        .containsEntry("iss", "cdp")
        .containsEntry("sub", keyName)
        .containsEntry("uri", "GET api.coinbase.com/api/v3/brokerage/products/BTC-USD/candles");
    long nbf = ((Number) claims.get("nbf")).longValue();
    long exp = ((Number) claims.get("exp")).longValue();
    assertThat(exp - nbf).isEqualTo(120L);
  }

  private static Map<String, Object> decodeSegment(String segment) {
    return JsonMapper.builder()
        .build()
        .readValue(Base64.getUrlDecoder().decode(segment), new TypeReference<>() {});
  }

  private static KeyPair generateEd25519KeyPair() throws Exception {
    return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
  }

  // PKCS#8 de Ed25519 = prefijo DER de 16 bytes + semilla de 32 bytes (RFC 8410).
  private static byte[] seedOf(KeyPair keyPair) {
    byte[] encoded = keyPair.getPrivate().getEncoded();
    return Arrays.copyOfRange(encoded, encoded.length - 32, encoded.length);
  }

  // X.509 SubjectPublicKeyInfo de Ed25519 = prefijo DER de 12 bytes + llave publica de 32 bytes.
  private static byte[] rawPublicOf(KeyPair keyPair) {
    byte[] encoded = keyPair.getPublic().getEncoded();
    return Arrays.copyOfRange(encoded, encoded.length - 32, encoded.length);
  }

  private static byte[] concat(byte[] first, byte[] second) {
    byte[] out = Arrays.copyOf(first, first.length + second.length);
    System.arraycopy(second, 0, out, first.length, second.length);
    return out;
  }

  private static String toPkcs8Pem(KeyPair keyPair) {
    String base64 =
        Base64.getMimeEncoder(64, new byte[] {'\n'})
            .encodeToString(keyPair.getPrivate().getEncoded());
    return "-----BEGIN PRIVATE KEY-----\n" + base64 + "\n-----END PRIVATE KEY-----\n";
  }
}
