package com.mx.cryptomonitor.unit.terminology.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * S2 (acordado con el frontend): {@code SHA256SUMS} cubre cada artefacto del contrato, en el
 * formato de {@code sha256sum} y sobre bytes LF ({@code .gitattributes} fija {@code eol=lf}). El
 * frontend lo verifica al sincronizar su copia. Detecta desalineación o edición accidental, no
 * autenticidad.
 */
class TerminologyContractChecksumsTest {

  private static final Path CONTRACT_DIR = Path.of("docs/contracts/terminology");
  private static final Path SUMS = CONTRACT_DIR.resolve("SHA256SUMS");

  @Test
  @DisplayName("SHA256SUMS lista exactamente los artefactos del contrato")
  void sumsCoverEveryArtifact() throws IOException {
    Set<String> artifacts;
    try (Stream<Path> files = Files.list(CONTRACT_DIR)) {
      artifacts =
          files
              .filter(Files::isRegularFile)
              .map(f -> f.getFileName().toString())
              .filter(name -> !name.equals("SHA256SUMS"))
              .collect(Collectors.toSet());
    }
    assertThat(declaredSums().keySet()).isEqualTo(artifacts);
  }

  @Test
  @DisplayName("Cada suma coincide con los bytes del artefacto, que usa fin de línea LF")
  void sumsMatchArtifacts() throws Exception {
    for (Map.Entry<String, String> entry : declaredSums().entrySet()) {
      byte[] bytes = Files.readAllBytes(CONTRACT_DIR.resolve(entry.getKey()));
      assertThat(bytes)
          .as("%s tiene CR: debe ir con LF", entry.getKey())
          .doesNotContain((byte) '\r');

      String actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
      assertThat(actual)
          .as(
              "Suma de %s desactualizada; la línea correcta es: %s  %s",
              entry.getKey(), actual, entry.getKey())
          .isEqualTo(entry.getValue());
    }
  }

  private static Map<String, String> declaredSums() throws IOException {
    Map<String, String> sums = new TreeMap<>();
    for (String line : Files.readAllLines(SUMS)) {
      if (line.isBlank()) {
        continue;
      }
      assertThat(line).as("formato de sha256sum").matches("^[0-9a-f]{64}  [!-~]+$");
      sums.put(line.substring(66), line.substring(0, 64));
    }
    return sums;
  }
}
