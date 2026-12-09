package com.mx.cryptomonitor.ratebook.domain.model;

import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Diferencias entre un borrador y la versión vigente (ADR-0047 D3, D4).
 *
 * <p>Un cambio es <b>retroactivo</b> si altera lo que ya rigió: se comparan solo los tramos ya
 * iniciados, recortados a hoy. Cerrar a futuro una regla vigente (ponerle {@code validTo} después
 * de hoy) no es retroactivo; cambiar su tasa desde una fecha pasada, sí.
 *
 * @param added firmas que están en el borrador y no en la vigente
 * @param removed firmas que están en la vigente y no en el borrador
 * @param changedStartedRuleKeys reglas cuyo pasado cambia (para el impacto)
 */
public record RatebookDiff(
    Set<String> added,
    Set<String> removed,
    boolean retroactive,
    Set<String> changedStartedRuleKeys) {

  public static RatebookDiff between(
      List<TaxRuleLine> currentTax,
      List<FeeRuleLine> currentFees,
      List<TaxRuleLine> draftTax,
      List<FeeRuleLine> draftFees,
      LocalDate today) {
    Set<String> current = new LinkedHashSet<>();
    currentTax.forEach(l -> current.add(l.signature()));
    currentFees.forEach(l -> current.add(l.signature()));
    Set<String> draft = new LinkedHashSet<>();
    draftTax.forEach(l -> draft.add(l.signature()));
    draftFees.forEach(l -> draft.add(l.signature()));

    Set<String> added = new TreeSet<>(draft);
    added.removeAll(current);
    Set<String> removed = new TreeSet<>(current);
    removed.removeAll(draft);

    Set<String> currentPast = new LinkedHashSet<>();
    Set<String> currentPastKeys = new LinkedHashSet<>();
    currentTax.stream()
        .filter(l -> !l.getValidFrom().isAfter(today))
        .forEach(
            l -> {
              currentPast.add(past(l.ruleKey(), l.signature(), l.getValidTo(), today));
              currentPastKeys.add(l.ruleKey());
            });
    currentFees.stream()
        .filter(l -> !l.getValidFrom().isAfter(today))
        .forEach(
            l -> {
              currentPast.add(past(l.ruleKey(), l.signature(), l.getValidTo(), today));
              currentPastKeys.add(l.ruleKey());
            });
    Set<String> draftPast = new LinkedHashSet<>();
    Set<String> changedKeys = new TreeSet<>();
    draftTax.stream()
        .filter(l -> !l.getValidFrom().isAfter(today))
        .forEach(l -> draftPast.add(past(l.ruleKey(), l.signature(), l.getValidTo(), today)));
    draftFees.stream()
        .filter(l -> !l.getValidFrom().isAfter(today))
        .forEach(l -> draftPast.add(past(l.ruleKey(), l.signature(), l.getValidTo(), today)));

    for (String s : symmetricDifference(currentPast, draftPast)) {
      changedKeys.add(s.substring(0, s.indexOf('|')));
    }
    // Una regla vigente que desaparece por completo también cambia el pasado.
    boolean retroactive = !changedKeys.isEmpty();
    if (currentPastKeys.isEmpty()) {
      // Sin versión vigente no hay pasado que reescribir: la primera publicación no es retroactiva.
      retroactive = false;
      changedKeys.clear();
    }
    return new RatebookDiff(added, removed, retroactive, changedKeys);
  }

  /**
   * Firma del tramo ya transcurrido: la vigencia se recorta a hoy, para que cerrar una regla a
   * futuro no cuente como cambio del pasado.
   */
  private static String past(String ruleKey, String signature, LocalDate validTo, LocalDate today) {
    LocalDate end = validTo == null || validTo.isAfter(today) ? today : validTo;
    String withoutValidity = signature.replaceFirst("@[^=]*=", "=");
    // La llave de una tarifa ya contiene ".." (los límites del escalón): se busca después de '@'.
    int at = signature.indexOf('@');
    String from = signature.substring(at + 1, signature.indexOf("..", at));
    return ruleKey + "|" + from + ".." + end + withoutValidity.substring(ruleKey.length());
  }

  private static Set<String> symmetricDifference(Set<String> a, Set<String> b) {
    Set<String> result = new LinkedHashSet<>(a);
    result.removeAll(b);
    Set<String> onlyB = new LinkedHashSet<>(b);
    onlyB.removeAll(a);
    result.addAll(onlyB);
    return result;
  }
}
