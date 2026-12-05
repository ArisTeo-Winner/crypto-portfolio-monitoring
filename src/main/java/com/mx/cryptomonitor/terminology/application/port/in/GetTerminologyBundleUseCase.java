package com.mx.cryptomonitor.terminology.application.port.in;

import com.mx.cryptomonitor.terminology.application.dto.response.TerminologyBundleResponse;
import com.mx.cryptomonitor.terminology.domain.model.TermContext;

public interface GetTerminologyBundleUseCase {

  TerminologyBundleResponse bundle(TermContext context);
}
