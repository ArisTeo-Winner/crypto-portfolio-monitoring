package com.mx.cryptomonitor.shared.infrastructure.outbound.mail;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.shared.application.port.out.EmailTemplate;
import com.mx.cryptomonitor.shared.application.port.out.EmailTemplateRenderer;
import com.samskivert.mustache.Mustache;
import com.samskivert.mustache.Template;

/**
 * Rellena con JMustache el HTML exportado de React Email (ADR-0059 D2). Carga y compila todas las
 * plantillas al arrancar: si falta un archivo, aparece una variable no declarada o un marcador sin
 * escapar, la aplicación no arranca. Nunca registra variables ni el resultado.
 */
@Component
public class MustacheEmailTemplateRenderer implements EmailTemplateRenderer {

  static final String BASE_PATH = "templates/email/";
  static final List<String> LOCALES = List.of("es", "en");
  private static final String DEFAULT_LOCALE = "es";

  private static final Pattern PLACEHOLDER =
      Pattern.compile("\\{\\{\\s*[#^/]?\\s*([A-Za-z][A-Za-z0-9_]*)\\s*}}");
  private static final Pattern UNESCAPED = Pattern.compile("\\{\\{\\{|\\{\\{\\s*&");

  private final Map<EmailTemplate, Map<String, Compiled>> templates =
      new EnumMap<>(EmailTemplate.class);

  public MustacheEmailTemplateRenderer() {
    Mustache.Compiler htmlCompiler = Mustache.compiler().escapeHTML(true).emptyStringIsFalse(true);
    Mustache.Compiler plainCompiler =
        Mustache.compiler().escapeHTML(false).emptyStringIsFalse(true);
    for (EmailTemplate template : EmailTemplate.values()) {
      Map<String, Compiled> byLocale = new HashMap<>();
      Set<String> used = new HashSet<>();
      for (String locale : LOCALES) {
        String base = template.fileName() + "." + locale;
        String html = load(base + ".html");
        String text = load(base + ".txt");
        String subject = load(base + ".subject").strip();
        verify(base + ".html", html, template, used);
        verify(base + ".txt", text, template, used);
        if (!placeholders(subject).isEmpty()) {
          throw new IllegalStateException(
              base + ".subject no puede llevar variables (ADR-0059 S6)");
        }
        byLocale.put(
            locale, new Compiled(subject, htmlCompiler.compile(html), plainCompiler.compile(text)));
      }
      if (!used.equals(template.variables())) {
        throw new IllegalStateException(
            template.fileName()
                + ": las plantillas usan "
                + new TreeSet<>(used)
                + " pero EmailTemplate declara "
                + new TreeSet<>(template.variables()));
      }
      templates.put(template, Map.copyOf(byLocale));
    }
  }

  @Override
  public RenderedEmail render(
      EmailTemplate template, String locale, Map<String, String> variables) {
    Map<String, String> context = validated(template, variables);
    Compiled compiled = templates.get(template).get(resolveLocale(locale));
    return new RenderedEmail(
        compiled.subject(), compiled.html().execute(context), compiled.text().execute(context));
  }

  static String resolveLocale(String locale) {
    if (locale == null) {
      return DEFAULT_LOCALE;
    }
    String normalized = locale.strip().toLowerCase(Locale.ROOT);
    return LOCALES.contains(normalized) ? normalized : DEFAULT_LOCALE;
  }

  private static Map<String, String> validated(
      EmailTemplate template, Map<String, String> variables) {
    if (variables == null || !variables.keySet().equals(template.variables())) {
      throw new IllegalArgumentException(
          template.fileName()
              + " requiere exactamente las variables "
              + new TreeSet<>(template.variables()));
    }
    Map<String, String> context = new HashMap<>();
    variables.forEach(
        (name, value) -> {
          String safe = value == null ? "" : value;
          if (EmailTemplate.isUrlVariable(name) && !isSafeUrl(safe)) {
            throw new IllegalArgumentException(
                template.fileName() + ": la variable " + name + " no es una URL segura");
          }
          context.put(name, safe);
        });
    return context;
  }

  static boolean isSafeUrl(String value) {
    try {
      URI uri = new URI(value);
      String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
      String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
      if (host.isEmpty() || uri.getUserInfo() != null) {
        return false;
      }
      return "https".equals(scheme)
          || ("http".equals(scheme) && ("localhost".equals(host) || "127.0.0.1".equals(host)));
    } catch (java.net.URISyntaxException ex) {
      return false;
    }
  }

  private static void verify(
      String file, String content, EmailTemplate template, Set<String> used) {
    if (UNESCAPED.matcher(content).find()) {
      throw new IllegalStateException(file + ": {{{ }}} y {{& }} están prohibidos (ADR-0059 S1)");
    }
    for (String name : placeholders(content)) {
      if (!template.variables().contains(name)) {
        throw new IllegalStateException(file + ": variable no declarada " + name);
      }
      used.add(name);
    }
  }

  static Set<String> placeholders(String content) {
    Set<String> found = new HashSet<>();
    Matcher matcher = PLACEHOLDER.matcher(content);
    while (matcher.find()) {
      found.add(matcher.group(1));
    }
    return found;
  }

  private static String load(String file) {
    ClassLoader loader = MustacheEmailTemplateRenderer.class.getClassLoader();
    try (InputStream in = loader.getResourceAsStream(BASE_PATH + file)) {
      if (in == null) {
        throw new IllegalStateException(
            "Falta la plantilla " + BASE_PATH + file + " (ejecuta npm run export, ADR-0059)");
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException ex) {
      throw new IllegalStateException("No se pudo leer " + BASE_PATH + file, ex);
    }
  }

  private record Compiled(String subject, Template html, Template text) {}
}
