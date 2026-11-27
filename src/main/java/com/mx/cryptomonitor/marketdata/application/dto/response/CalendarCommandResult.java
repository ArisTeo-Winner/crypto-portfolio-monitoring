package com.mx.cryptomonitor.marketdata.application.dto.response;

/**
 * Resultado de un comando con {@code Idempotency-Key}: {@code replayed} indica que la misma llave
 * ya había creado el recurso y se devuelve el existente sin repetir la acción (200 en vez de 201).
 */
public record CalendarCommandResult<T>(T body, boolean replayed) {}
