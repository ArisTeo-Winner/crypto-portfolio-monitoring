package com.mx.cryptomonitor.transaction.application.port.in;

import java.util.UUID;

import com.mx.cryptomonitor.transaction.application.dto.request.FeeQuoteQuery;
import com.mx.cryptomonitor.transaction.application.dto.response.FeeQuoteResponse;

/**
 * Propone comisión e IVA para el alta de una operación (ADR-0047 D6) con la tarifa publicada del
 * broker y el escalón del usuario. Es una propuesta: lo que se registra es lo que el usuario
 * capture o lo que diga el comprobante.
 */
public interface QuoteBrokerFeeUseCase {

  FeeQuoteResponse quote(UUID userId, FeeQuoteQuery query);
}
