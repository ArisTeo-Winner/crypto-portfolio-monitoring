package com.mx.cryptomonitor.portfolio.application.service;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.portfolio.application.port.in.PortfolioListingIdentityPort;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioEntryRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class PortfolioListingIdentityService implements PortfolioListingIdentityPort {

  private final PortfolioEntryRepository portfolioEntryRepository;

  /**
   * UPDATE directo y no load+save: la posición tiene {@code @Version} y la recalculan a la vez el
   * scheduler de precios y el registro de operaciones. Estos cuatro campos no participan en esos
   * cálculos, así que no hace falta pelear por la versión.
   */
  @Override
  @Transactional
  public void updateListingIdentity(
      UUID portfolioEntryId,
      String shareClassFigi,
      String compositeFigi,
      String mic,
      String quoteCurrency) {
    portfolioEntryRepository.updateListingIdentity(
        portfolioEntryId, shareClassFigi, compositeFigi, mic, quoteCurrency);
  }
}
