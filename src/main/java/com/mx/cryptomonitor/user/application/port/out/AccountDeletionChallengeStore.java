package com.mx.cryptomonitor.user.application.port.out;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Reto de la eliminación de cuenta (ADR-0058 D3): un código de 6 dígitos y un enlace que valen lo
 * mismo, vigentes 15 min y con tope de intentos. Solo se guardan sus HMAC; usar uno invalida el
 * otro, y emitir de nuevo invalida ambos.
 */
public interface AccountDeletionChallengeStore {

  int MAX_ATTEMPTS = 5;
  int MAX_RESENDS = 3;

  Duration ttl();

  /** Reto nuevo; reemplaza el vigente y reinicia los reenvíos. */
  Issued issue(UUID userId, String locale, Instant now);

  /**
   * Reenvío: código y enlace nuevos, mismo idioma. Vacío si no hay reto vigente.
   *
   * @throws com.mx.cryptomonitor.user.domain.exception.AccountDeletionResendNotAllowedException si
   *     aún no toca o se agotaron los reenvíos
   */
  Optional<Issued> reissue(UUID userId, Instant now);

  Optional<Challenge> find(UUID userId, Instant now);

  /** Cada intento cuenta; al acertar o agotar los intentos el reto se borra. */
  CodeCheck verifyCode(UUID userId, String code);

  /** Canje atómico del enlace: un solo uso, y solo si es el vigente de su usuario. */
  Optional<Redeemed> consumeLink(String linkToken);

  record Challenge(
      String locale, Instant expiresAt, Instant resendAvailableAt, int resendsRemaining) {}

  /** Lo que va en el correo; nunca se guarda en claro. */
  record Issued(String code, String linkToken, Challenge challenge) {
    @Override
    public String toString() {
      return "Issued[REDACTED]";
    }
  }

  record CodeCheck(boolean challengeFound, boolean matched, int attemptsRemaining, String locale) {

    public static CodeCheck noChallenge() {
      return new CodeCheck(false, false, 0, null);
    }
  }

  record Redeemed(UUID userId, String locale) {}
}
