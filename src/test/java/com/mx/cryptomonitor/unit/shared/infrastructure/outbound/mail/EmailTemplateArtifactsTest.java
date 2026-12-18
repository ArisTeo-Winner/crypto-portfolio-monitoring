package com.mx.cryptomonitor.unit.shared.infrastructure.outbound.mail;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.shared.application.port.out.EmailTemplate;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * ADR-0059 D4: lo exportado de React Email está completo, sin editar a mano y alineado con {@link
 * EmailTemplate}. Si falla tras cambiar un {@code .tsx}, ejecuta {@code npm run export} en {@code
 * email-templates/} y commitea el resultado.
 */
class EmailTemplateArtifactsTest {

  private static final Path DIR = Path.of("src/main/resources/templates/email");
  private static final Set<String> LOCALES = Set.of("es", "en");
  private static final Pattern PLACEHOLDER =
      Pattern.compile("\\{\\{\\s*[#^/]?\\s*([A-Za-z][A-Za-z0-9_]*)\\s*}}");

  @Test
  @DisplayName("SHA256SUMS cubre cada archivo exportado y coincide con sus bytes LF")
  void checksumsMatch() throws Exception {
    Map<String, String> sums = new TreeMap<>();
    for (String line : Files.readAllLines(DIR.resolve("SHA256SUMS"))) {
      if (!line.isBlank()) {
        assertThat(line).matches("^[0-9a-f]{64}  [!-~]+$");
        sums.put(line.substring(66), line.substring(0, 64));
      }
    }
    assertThat(sums.keySet()).isEqualTo(exportedFiles());

    for (Map.Entry<String, String> entry : sums.entrySet()) {
      byte[] bytes = Files.readAllBytes(DIR.resolve(entry.getKey()));
      assertThat(bytes)
          .as("%s tiene CR: debe ir con LF", entry.getKey())
          .doesNotContain((byte) '\r');
      String actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
      assertThat(actual)
          .as("%s cambió sin volver a exportar (npm run export)", entry.getKey())
          .isEqualTo(entry.getValue());
    }
  }

  @Test
  @DisplayName("Cada EmailTemplate tiene html, txt y subject en es y en, y nada más")
  void everyTemplateHasEveryFile() throws IOException {
    Set<String> expected = new TreeSet<>(Set.of("manifest.json"));
    for (EmailTemplate template : EmailTemplate.values()) {
      for (String locale : LOCALES) {
        for (String ext : Set.of("html", "txt", "subject")) {
          expected.add(template.fileName() + "." + locale + "." + ext);
        }
      }
    }
    assertThat(exportedFiles()).isEqualTo(expected);
  }

  @Test
  @DisplayName("manifest.json declara exactamente las variables de EmailTemplate")
  void manifestMatchesTheEnum() throws IOException {
    JsonNode templates =
        new ObjectMapper().readTree(DIR.resolve("manifest.json").toFile()).get("templates");
    Set<String> names = new TreeSet<>();
    templates.propertyNames().forEach(names::add);
    assertThat(names)
        .isEqualTo(
            Stream.of(EmailTemplate.values())
                .map(EmailTemplate::fileName)
                .collect(Collectors.toCollection(TreeSet::new)));

    for (EmailTemplate template : EmailTemplate.values()) {
      Set<String> declared = new TreeSet<>();
      templates.get(template.fileName()).get("variables").forEach(v -> declared.add(v.asString()));
      assertThat(declared).as(template.fileName()).isEqualTo(new TreeSet<>(template.variables()));
    }
  }

  @Test
  @DisplayName("Sin marcadores sin escapar, sin variables en el asunto ni recursos de terceros")
  void securityRules() throws IOException {
    for (String file : exportedFiles()) {
      String content = Files.readString(DIR.resolve(file), StandardCharsets.UTF_8);
      assertThat(content).as(file).doesNotContain("{{{").doesNotContainPattern("\\{\\{\\s*&");
      if (file.endsWith(".subject")) {
        assertThat(PLACEHOLDER.matcher(content).find()).as(file).isFalse();
      }
      if (file.endsWith(".html")) {
        assertThat(content)
            .as("%s no debe cargar imágenes, fuentes ni scripts externos (ADR-0059 S4)", file)
            .doesNotContainPattern("(?i)<img\\b")
            .doesNotContainPattern("(?i)<script\\b")
            .doesNotContainPattern("(?i)<link\\b[^>]*stylesheet")
            .doesNotContainPattern("(?i)@import");
        Matcher matcher = PLACEHOLDER.matcher(content);
        while (matcher.find()) {
          assertThat(matcher.group(1)).as(file).matches("[A-Za-z][A-Za-z0-9_]*");
        }
      }
    }
  }

  private static Set<String> exportedFiles() throws IOException {
    try (Stream<Path> files = Files.list(DIR)) {
      return files
          .filter(Files::isRegularFile)
          .map(f -> f.getFileName().toString())
          .filter(name -> !name.equals("SHA256SUMS"))
          .collect(Collectors.toCollection(TreeSet::new));
    }
  }
}
