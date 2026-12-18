package com.mx.cryptomonitor.user.application.dto.response;

import java.time.Instant;

/** Solicitud en gracia (ADR-0058 contrato {@code DeletionScheduledResponse}). */
public record AccountDeletionScheduledResponse(
    String status, Instant scheduledFor, long gracePeriodDays) {}
