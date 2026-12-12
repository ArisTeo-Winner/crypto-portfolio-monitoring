package com.mx.cryptomonitor.integration.support;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.mx.cryptomonitor.portfolio.domain.model.Portfolio;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioIcon;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioRepository;

/**
 * Siembra el portafolio predeterminado de un usuario de prueba. La app ya no lo crea sola (ADR-0052
 * R3b: una cuenta nueva arranca sin portafolios), así que las pruebas que registran movimientos lo
 * siembran como lo haría el usuario al crear su primer portafolio.
 */
public final class DefaultPortfolioSeeder {

  private DefaultPortfolioSeeder() {}

  public static Portfolio seed(PortfolioRepository repository, UUID userId) {
    return repository
        .findActiveDefault(userId)
        .orElseGet(
            () -> {
              OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
              Portfolio portfolio =
                  Portfolio.builder()
                      .userId(userId)
                      .name("Mi portafolio")
                      .colorToken(1)
                      .isDefault(true)
                      .includeInOverview(true)
                      .sortOrder(0)
                      .createdAt(now)
                      .updatedAt(now)
                      .build();
              portfolio.applyIcon(PortfolioIcon.generated());
              return repository.saveAndFlush(portfolio);
            });
  }
}
