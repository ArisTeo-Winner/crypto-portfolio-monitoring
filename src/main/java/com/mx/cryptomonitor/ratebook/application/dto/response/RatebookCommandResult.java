package com.mx.cryptomonitor.ratebook.application.dto.response;

/**
 * Resultado de una creación idempotente: {@code replayed} si la misma {@code Idempotency-Key} ya
 * había creado el recurso (200 en lugar de 201).
 */
public record RatebookCommandResult<T>(T body, boolean replayed) {}
