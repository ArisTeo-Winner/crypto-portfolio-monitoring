package com.mx.cryptomonitor.user.application.service;

import java.util.Locale;
import java.util.Set;

/**
 * Resúmenes del cliente aptos para eventos y correos (ADR-0057 R2): IP enmascarada, navegador y
 * sistema sin el User-Agent completo, e idioma de una lista cerrada.
 */
public final class ClientContextSummary {

  public static final String DEFAULT_LOCALE = "es";
  private static final Set<String> SUPPORTED_LOCALES = Set.of("es", "en");

  private ClientContextSummary() {}

  /** {@code 189.203.10.4} → {@code 189.203.*.*}; IPv6 conserva los dos primeros grupos. */
  public static String maskIp(String ip) {
    if (ip == null || ip.isBlank()) {
      return "";
    }
    String value = ip.trim();
    if (value.contains(":")) {
      String[] groups = value.split(":");
      return groups.length >= 2 ? groups[0] + ":" + groups[1] + ":*" : "*";
    }
    String[] octets = value.split("\\.");
    return octets.length == 4 ? octets[0] + "." + octets[1] + ".*.*" : "*";
  }

  /** {@code "Chrome · Windows"}; vacío si no se reconoce. */
  public static String summarizeUserAgent(String userAgent) {
    if (userAgent == null || userAgent.isBlank()) {
      return "";
    }
    String ua = userAgent.toLowerCase(Locale.ROOT);
    String browser;
    if (ua.contains("edg/")) {
      browser = "Edge";
    } else if (ua.contains("opr/") || ua.contains("opera")) {
      browser = "Opera";
    } else if (ua.contains("firefox/")) {
      browser = "Firefox";
    } else if (ua.contains("chrome/") || ua.contains("crios/")) {
      browser = "Chrome";
    } else if (ua.contains("safari/")) {
      browser = "Safari";
    } else {
      browser = "";
    }
    String os;
    if (ua.contains("windows")) {
      os = "Windows";
    } else if (ua.contains("android")) {
      os = "Android";
    } else if (ua.contains("iphone") || ua.contains("ipad")) {
      os = "iOS";
    } else if (ua.contains("mac os x") || ua.contains("macintosh")) {
      os = "macOS";
    } else if (ua.contains("linux")) {
      os = "Linux";
    } else {
      os = "";
    }
    if (browser.isEmpty() || os.isEmpty()) {
      return browser + os;
    }
    return browser + " · " + os;
  }

  /** Idioma explícito si es válido; si no, el primero de {@code Accept-Language}; si no, es. */
  public static String resolveLocale(String explicit, String acceptLanguage) {
    String fromExplicit = normalize(explicit);
    if (fromExplicit != null) {
      return fromExplicit;
    }
    if (acceptLanguage != null) {
      for (String part : acceptLanguage.split(",")) {
        String tag = part.split(";")[0].trim();
        String language = normalize(tag.length() >= 2 ? tag.substring(0, 2) : tag);
        if (language != null) {
          return language;
        }
      }
    }
    return DEFAULT_LOCALE;
  }

  private static String normalize(String locale) {
    if (locale == null) {
      return null;
    }
    String value = locale.trim().toLowerCase(Locale.ROOT);
    return SUPPORTED_LOCALES.contains(value) ? value : null;
  }
}
