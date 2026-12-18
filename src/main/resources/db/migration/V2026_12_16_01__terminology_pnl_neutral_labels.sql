-- ADR-0049 D7: "Ganancia ..." se lee mal cuando la cifra es negativa (las definiciones ya dicen
-- que puede serlo). Decisión del dueño (2026-12-16): etiquetas neutrales al signo en fin.pnl.*.
-- Cambia solo la etiqueta; la etiqueta corta y la definición siguen igual. Patch del concepto y
-- del paquete (ADR-0049: patch = etiquetas o definiciones).
UPDATE terminology.concept_variant
   SET label = 'Resultado no realizado'
 WHERE concept_id = 'fin.pnl.unrealized'
   AND locale = 'es'
   AND label = 'Ganancia no realizada';

UPDATE terminology.concept_variant
   SET label = 'Unrealized result'
 WHERE concept_id = 'fin.pnl.unrealized'
   AND locale = 'en'
   AND label = 'Unrealized gain';

UPDATE terminology.concept_variant
   SET label = 'Resultado realizado'
 WHERE concept_id = 'fin.pnl.realized'
   AND locale = 'es'
   AND label = 'Ganancia realizada';

UPDATE terminology.concept_variant
   SET label = 'Realized result'
 WHERE concept_id = 'fin.pnl.realized'
   AND locale = 'en'
   AND label = 'Realized gain';

UPDATE terminology.concept_variant
   SET label = 'Resultado total'
 WHERE concept_id = 'fin.pnl.allTime'
   AND locale = 'es'
   AND label = 'Ganancia total';

UPDATE terminology.concept_variant
   SET label = 'Total result'
 WHERE concept_id = 'fin.pnl.allTime'
   AND locale = 'en'
   AND label = 'All-time profit';

UPDATE terminology.concept
   SET concept_version = '1.0.1'
 WHERE id IN ('fin.pnl.unrealized', 'fin.pnl.realized', 'fin.pnl.allTime')
   AND concept_version = '1.0.0';

INSERT INTO terminology.bundle_release (version, released_at, changelog) VALUES
('1.1.1', TIMESTAMPTZ '2026-12-16 12:00:00+00',
 'Etiquetas fin.pnl.* neutrales al signo. unrealized: "Ganancia no realizada" -> "Resultado no '
 || 'realizado" / "Unrealized gain" -> "Unrealized result"; realized: "Ganancia realizada" -> '
 || '"Resultado realizado" / "Realized gain" -> "Realized result"; allTime: "Ganancia total" -> '
 || '"Resultado total" / "All-time profit" -> "Total result".');
