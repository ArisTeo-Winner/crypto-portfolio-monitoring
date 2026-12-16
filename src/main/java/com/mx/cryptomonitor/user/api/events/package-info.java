/**
 * Eventos de dominio del módulo {@code user} (ADR-0057). Sin secretos ni correo o teléfono: solo
 * {@code userId} y contexto enmascarado. Hoy solo los consume el propio módulo; cuando otro módulo
 * los escuche, este paquete se declara como named interface.
 */
package com.mx.cryptomonitor.user.api.events;
