package com.mx.cryptomonitor.terminology.infrastructure.inbound.rest;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import tools.jackson.databind.ObjectMapper;

/**
 * ETag fuerte {@code prefijo-versión-hash} (FDR-02). El hash (SHA-256 del cuerpo, 16 hex) hace que
 * el ETag cambie aunque alguien modifique un término sin subir la versión (ADR-0049, riesgos).
 */
@Component
@RequiredArgsConstructor
public class TerminologyEtagCalculator {

  private static final int HASH_BYTES = 8;

  private final ObjectMapper objectMapper;

  /** Sin comillas: {@code ResponseEntity.eTag} las agrega. */
  public String of(String prefix, String version, Object body) {
    byte[] digest = sha256(objectMapper.writeValueAsBytes(body));
    return prefix + "-" + version + "-" + HexFormat.of().formatHex(digest, 0, HASH_BYTES);
  }

  private static byte[] sha256(byte[] bytes) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(bytes);
    } catch (NoSuchAlgorithmException ex) {
      throw new IllegalStateException("SHA-256 no disponible en la JVM", ex);
    }
  }
}
