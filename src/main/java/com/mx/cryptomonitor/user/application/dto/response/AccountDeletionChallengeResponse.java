package com.mx.cryptomonitor.user.application.dto.response;

/** Reto enviado (ADR-0058 contrato {@code ChallengeSentResponse}). */
public record AccountDeletionChallengeResponse(
    String status,
    String maskedEmail,
    long expiresInSeconds,
    long resendAvailableInSeconds,
    int resendsRemaining) {

  public static final String CHALLENGE_SENT = "CHALLENGE_SENT";
}
