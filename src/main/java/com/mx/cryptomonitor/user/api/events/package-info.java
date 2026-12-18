/**
 * Eventos de dominio del módulo {@code user} (ADR-0057). Sin secretos ni correo o teléfono: solo
 * {@code userId} y contexto enmascarado. Los de borrado de cuenta (ADR-0058 D4) los escuchan los
 * módulos dueños de datos; {@code user} es un módulo abierto, así que no hace falta named
 * interface.
 */
package com.mx.cryptomonitor.user.api.events;
