package com.mx.cryptomonitor.user.application.dto.response;

import java.time.LocalDate;
import java.time.LocalDateTime;

public record UserResponse(
    String username,
    String email,
    String firstName,
    String lastName,
    String phoneNumber,
    String address,
    String city,
    String state,
    String postalCode,
    String country,
    LocalDate dateOfBirth,
    boolean active,
    LocalDateTime createdAt,
    String preferredCurrency,
    String timezone,
    String bio,
    String lastActivePortfolioId,
    // ADR-0057: el frontend decide con esto si pide el código de verificación.
    boolean emailVerified) {

  /** Compat: sin emailVerified (tests y callers previos a ADR-0057). */
  public UserResponse(
      String username,
      String email,
      String firstName,
      String lastName,
      String phoneNumber,
      String address,
      String city,
      String state,
      String postalCode,
      String country,
      LocalDate dateOfBirth,
      boolean active,
      LocalDateTime createdAt,
      String preferredCurrency,
      String timezone,
      String bio,
      String lastActivePortfolioId) {
    this(
        username,
        email,
        firstName,
        lastName,
        phoneNumber,
        address,
        city,
        state,
        postalCode,
        country,
        dateOfBirth,
        active,
        createdAt,
        preferredCurrency,
        timezone,
        bio,
        lastActivePortfolioId,
        false);
  }

  /** Compat: sin lastActivePortfolioId (tests y callers previos a ADR-0052). */
  public UserResponse(
      String username,
      String email,
      String firstName,
      String lastName,
      String phoneNumber,
      String address,
      String city,
      String state,
      String postalCode,
      String country,
      LocalDate dateOfBirth,
      boolean active,
      LocalDateTime createdAt,
      String preferredCurrency,
      String timezone,
      String bio) {
    this(
        username,
        email,
        firstName,
        lastName,
        phoneNumber,
        address,
        city,
        state,
        postalCode,
        country,
        dateOfBirth,
        active,
        createdAt,
        preferredCurrency,
        timezone,
        bio,
        null,
        false);
  }
}
