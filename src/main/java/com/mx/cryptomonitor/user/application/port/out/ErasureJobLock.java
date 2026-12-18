package com.mx.cryptomonitor.user.application.port.out;

import java.time.Duration;
import java.util.Optional;

/** Candado distribuido para que el job de borrado no corra en dos instancias a la vez. */
public interface ErasureJobLock {

  /** Devuelve el dueño del candado si se obtuvo; vence solo tras {@code ttl}. */
  Optional<String> tryAcquire(Duration ttl);

  /** Solo libera si el candado sigue siendo de {@code owner}. */
  void release(String owner);
}
