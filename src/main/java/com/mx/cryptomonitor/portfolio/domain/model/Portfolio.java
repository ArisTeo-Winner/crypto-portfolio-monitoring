package com.mx.cryptomonitor.portfolio.domain.model;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.regex.Pattern;

import org.hibernate.annotations.DynamicUpdate;

import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioInvalidRequestException;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Agregado raíz de espacio de trabajo de inversiones (ADR-0052). El nombre es texto libre del
 * usuario y nunca se interpreta ni traduce (R1).
 */
@Data
@Entity
@DynamicUpdate
@Table(name = "portfolios")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Portfolio {

  public static final int MAX_PORTFOLIOS_PER_USER = 50;
  public static final int MAX_NAME_LENGTH = 40;
  public static final int MIN_COLOR_TOKEN = 1;
  public static final int MAX_COLOR_TOKEN = 12;
  public static final long RETENTION_DAYS = 30L;

  private static final Pattern FORBIDDEN_NAME_CHARS = Pattern.compile("[<>\\u0000-\\u001F\\u007F]");

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  @Column(name = "portfolio_id", nullable = false, updatable = false)
  private UUID portfolioId;

  @Column(name = "user_id", nullable = false, updatable = false)
  private UUID userId;

  @Column(name = "name", nullable = false, length = 40)
  private String name;

  @Enumerated(EnumType.STRING)
  @Column(name = "icon_type", nullable = false, length = 16)
  @Builder.Default
  private PortfolioIconType iconType = PortfolioIconType.GENERATED;

  @Column(name = "icon_emoji", length = 16)
  private String iconEmoji;

  @Column(name = "color_token", nullable = false)
  @Builder.Default
  private int colorToken = 1;

  @Column(name = "is_default", nullable = false)
  @Builder.Default
  private boolean isDefault = false;

  @Column(name = "was_default", nullable = false)
  @Builder.Default
  private boolean wasDefault = false;

  @Column(name = "include_in_overview", nullable = false)
  @Builder.Default
  private boolean includeInOverview = true;

  @Column(name = "sort_order", nullable = false)
  private int sortOrder;

  @Column(name = "created_at", nullable = false, updatable = false)
  @Builder.Default
  private OffsetDateTime createdAt = OffsetDateTime.now(ZoneOffset.UTC);

  @Column(name = "updated_at", nullable = false)
  @Builder.Default
  private OffsetDateTime updatedAt = OffsetDateTime.now(ZoneOffset.UTC);

  @Column(name = "deleted_at")
  private OffsetDateTime deletedAt;

  @Column(name = "purge_after")
  private OffsetDateTime purgeAfter;

  public static String validateAndNormalizeName(String rawName) {
    if (rawName == null) {
      throw new PortfolioInvalidRequestException("El nombre del portafolio es obligatorio");
    }
    String trimmed = rawName.trim();
    if (trimmed.isEmpty() || trimmed.length() > MAX_NAME_LENGTH) {
      throw new PortfolioInvalidRequestException(
          "El nombre del portafolio debe medir entre 1 y 40 caracteres");
    }
    if (FORBIDDEN_NAME_CHARS.matcher(trimmed).find()) {
      throw new PortfolioInvalidRequestException(
          "El nombre del portafolio contiene caracteres no permitidos");
    }
    return trimmed;
  }

  public static int validateColorToken(Integer token) {
    if (token == null || token < MIN_COLOR_TOKEN || token > MAX_COLOR_TOKEN) {
      throw new PortfolioInvalidRequestException("El token de color debe estar entre 1 y 12");
    }
    return token;
  }

  public void applyIcon(PortfolioIcon icon) {
    PortfolioIcon validated = PortfolioIcon.validated(icon.type(), icon.emoji());
    this.iconType = validated.type();
    this.iconEmoji = validated.emoji();
  }

  public PortfolioIcon toIcon() {
    return new PortfolioIcon(
        iconType == null ? PortfolioIconType.GENERATED : iconType,
        iconType == PortfolioIconType.EMOJI ? iconEmoji : null);
  }

  public void softDelete(OffsetDateTime now) {
    this.deletedAt = now;
    this.purgeAfter = now.plusDays(RETENTION_DAYS);
    this.wasDefault = this.isDefault;
    this.isDefault = false;
    this.updatedAt = now;
  }

  public boolean restore(OffsetDateTime now) {
    this.deletedAt = null;
    this.purgeAfter = null;
    boolean restoreDefault = this.wasDefault;
    this.wasDefault = false;
    this.updatedAt = now;
    return restoreDefault;
  }
}
