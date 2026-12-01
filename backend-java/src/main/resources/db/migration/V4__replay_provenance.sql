-- Preserve demo/model provenance alongside every stored curve. Legacy rows stay unknown.
ALTER TABLE forecast_run ADD COLUMN semantics_json CLOB;
