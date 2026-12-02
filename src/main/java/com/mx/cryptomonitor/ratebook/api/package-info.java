/**
 * Única superficie pública del módulo {@code ratebook} (ADR-0047 D0): puerto de lectura, eventos y
 * sus tipos. Ningún otro módulo usa entidades, repositorios ni tablas de {@code ratebook}.
 */
@org.springframework.modulith.NamedInterface("api")
package com.mx.cryptomonitor.ratebook.api;
