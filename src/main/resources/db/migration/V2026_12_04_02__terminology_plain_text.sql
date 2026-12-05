-- ADR-0049 D4 / ADR-0050 (S1, acordado con el frontend el 2026-12-04): el texto que se muestra es
-- texto plano, sin HTML ni Markdown. La base rechaza '<' y '>' para que una migración no pueda
-- sembrar marcado (XSS almacenado); el frontend, además, nunca lo inserta como HTML.
-- No cambia ningún texto, así que no publica versión nueva del paquete.
ALTER TABLE terminology.concept_variant
    ADD CONSTRAINT ck_terminology_variant_label_plain CHECK (label !~ '[<>]'),
    ADD CONSTRAINT ck_terminology_variant_short_plain
        CHECK (short_label IS NULL OR short_label !~ '[<>]'),
    ADD CONSTRAINT ck_terminology_variant_definition_plain CHECK (definition !~ '[<>]');

ALTER TABLE terminology.forbidden_term
    ADD CONSTRAINT ck_terminology_forbidden_term_plain CHECK (term !~ '[<>]');

ALTER TABLE terminology.concept
    ADD CONSTRAINT ck_terminology_concept_computation_plain
        CHECK (computation_method IS NULL OR computation_method !~ '[<>]');
