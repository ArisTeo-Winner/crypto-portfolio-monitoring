package com.mx.cryptomonitor.terminology.application.port.in;

import com.mx.cryptomonitor.terminology.application.dto.response.ConceptDetailResponse;

public interface GetConceptUseCase {

  ConceptDetailResponse concept(String conceptId);
}
