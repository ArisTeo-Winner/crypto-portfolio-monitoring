-- ADR-0039 F1: outbox transaccional del Event Publication Registry de Spring Modulith.
-- Copia literal del esquema v2 para PostgreSQL de spring-modulith-events-jdbc 2.0.8
-- (org/springframework/modulith/events/jdbc/schemas/v2/schema-postgresql.sql).
-- Si se actualiza Modulith, comparar contra ese archivo antes de subir de version.
CREATE TABLE IF NOT EXISTS event_publication
(
  id                     UUID NOT NULL,
  listener_id            TEXT NOT NULL,
  event_type             TEXT NOT NULL,
  serialized_event       TEXT NOT NULL,
  publication_date       TIMESTAMP WITH TIME ZONE NOT NULL,
  completion_date        TIMESTAMP WITH TIME ZONE,
  status                 TEXT,
  completion_attempts    INT,
  last_resubmission_date TIMESTAMP WITH TIME ZONE,
  PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS event_publication_serialized_event_hash_idx ON event_publication USING hash(serialized_event);
CREATE INDEX IF NOT EXISTS event_publication_by_completion_date_idx ON event_publication (completion_date);
