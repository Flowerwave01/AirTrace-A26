-- Monitoring is opt-in through a fresh live target or an explicit operator action.
CREATE TABLE station_monitor (
    station_id VARCHAR(32) PRIMARY KEY,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    started_at TIMESTAMP WITH TIME ZONE NOT NULL,
    last_scan_at TIMESTAMP WITH TIME ZONE,
    last_error VARCHAR(512),
    scan_count BIGINT NOT NULL DEFAULT 0
);
ALTER TABLE alert_event ADD COLUMN condition_key VARCHAR(32) NOT NULL DEFAULT 'DEFAULT';
CREATE INDEX idx_alert_condition ON alert_event(station_id,rule_code,condition_key,status);
