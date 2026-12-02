package com.mx.cryptomonitor.ratebook.domain.exception;

/** No existe la publicación o el ámbito pedido (404). */
public class RatebookNotFoundException extends RuntimeException {

  public RatebookNotFoundException(String message) {
    super(message);
  }
}
