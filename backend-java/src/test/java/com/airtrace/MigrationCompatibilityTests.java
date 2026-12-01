package com.airtrace;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;

class MigrationCompatibilityTests {
    @Test
    void upgradesV2WithoutDeletingLegacyDataOrInventingAlignmentEvidence() {
        String url = "jdbc:h2:mem:migration-check;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
        Flyway.configure().dataSource(url, "sa", "").target("2").load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
        jdbc.update("INSERT INTO fact_15min(station_id,ts_utc,rto_out_conc) VALUES ('A01',TIMESTAMP WITH TIME ZONE '2026-10-25 00:00:00Z',103.52)");
        jdbc.update("INSERT INTO alert_event(alert_id,station_id,rule_code,\"level\",\"value\",status) VALUES ('old','A01','R2_FORECAST','critical',106.02,'ACK')");
        jdbc.update("INSERT INTO forecast_run(station_id,issued_at,model_version,step_minutes,points_json) VALUES ('A01',TIMESTAMP WITH TIME ZONE '2026-10-25 00:00:00Z','old-provider',15,'[]')");
        Flyway.configure().dataSource(url, "sa", "").load().migrate();
        assertThat(jdbc.queryForObject("SELECT rto_out_conc FROM fact_15min", Double.class)).isEqualTo(103.52);
        assertThat(jdbc.queryForObject("SELECT alignment_offset_sec FROM fact_15min", Double.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT status FROM alert_event WHERE alert_id='old'", String.class)).isEqualTo("ACK");
        assertThat(jdbc.queryForObject("SELECT ack_at FROM alert_event WHERE alert_id='old'", java.time.OffsetDateTime.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT semantics_json FROM forecast_run", String.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT model_version FROM forecast_run", String.class)).isEqualTo("old-provider");
    }
}
