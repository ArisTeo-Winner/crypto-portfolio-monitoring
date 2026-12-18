-- ADR-0049 D7: la etiqueta corta de fin.pnl.allTime también debe leerse bien con cifra negativa.
-- Decisión del dueño (2026-12-16). Va aparte de V2026_12_16_01 porque esa ya está aplicada.
-- Patch del concepto y del paquete (ADR-0049: patch = etiquetas o definiciones).
UPDATE terminology.concept_variant
   SET short_label = 'Ganancia / Pérdida Total'
 WHERE concept_id = 'fin.pnl.allTime'
   AND locale = 'es'
   AND short_label = 'Ganancia total';

UPDATE terminology.concept_variant
   SET short_label = 'Total profit / loss'
 WHERE concept_id = 'fin.pnl.allTime'
   AND locale = 'en'
   AND short_label = 'All-time';

UPDATE terminology.concept
   SET concept_version = '1.0.2'
 WHERE id = 'fin.pnl.allTime'
   AND concept_version = '1.0.1';

INSERT INTO terminology.bundle_release (version, released_at, changelog) VALUES
('1.1.2', TIMESTAMPTZ '2026-12-16 18:00:00+00',
 'Etiqueta corta fin.pnl.allTime: "Ganancia total" -> "Ganancia / Pérdida Total" / "All-time" -> '
 || '"Total profit / loss".');
