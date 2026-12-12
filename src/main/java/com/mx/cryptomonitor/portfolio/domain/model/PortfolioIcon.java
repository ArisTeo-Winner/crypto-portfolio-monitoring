package com.mx.cryptomonitor.portfolio.domain.model;

import java.util.Set;

import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioInvalidRequestException;

/**
 * Icono del portafolio (ADR-0052 R11): patrón generado o un emoji de la lista cerrada. Nunca URL ni
 * SVG del usuario.
 */
public record PortfolioIcon(PortfolioIconType type, String emoji) {

  public static final Set<String> ALLOWED_EMOJIS =
      Set.of("💼", "🏦", "📈", "🌱", "🎯", "🛡️", "⚡", "🏠", "🎓", "🧭", "💎", "🔭");

  public static PortfolioIcon generated() {
    return new PortfolioIcon(PortfolioIconType.GENERATED, null);
  }

  public static PortfolioIcon validated(PortfolioIconType type, String emoji) {
    if (type == null) {
      throw new PortfolioInvalidRequestException("El tipo de icono es obligatorio");
    }
    if (type == PortfolioIconType.GENERATED) {
      return new PortfolioIcon(PortfolioIconType.GENERATED, null);
    }
    String normalized = emoji == null ? "" : emoji.trim();
    if (!ALLOWED_EMOJIS.contains(normalized)) {
      throw new PortfolioInvalidRequestException("El emoji seleccionado no está permitido");
    }
    return new PortfolioIcon(PortfolioIconType.EMOJI, normalized);
  }
}
