package com.mx.cryptomonitor.ratebook.domain.exception;

/** Transición inválida de la máquina de estados (409). */
public class RatebookStateException extends RuntimeException {

  public RatebookStateException(String message) {
    super(message);
  }
}
