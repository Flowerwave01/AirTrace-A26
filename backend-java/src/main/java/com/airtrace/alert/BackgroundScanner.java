package com.airtrace.alert;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty(name="app.alert.scan-enabled",havingValue="true",matchIfMissing=true)
public class BackgroundScanner {
    private static final Logger log=LoggerFactory.getLogger(BackgroundScanner.class);
    private final JdbcTemplate jdbc;
    private final AlertScanner scanner;
    public BackgroundScanner(JdbcTemplate jdbc,AlertScanner scanner) { this.jdbc=jdbc; this.scanner=scanner; }
    @Scheduled(fixedDelayString="${app.alert.scan-interval-ms:5000}",initialDelayString="${app.alert.scan-interval-ms:5000}")
    public void scan() {
        for(String station:jdbc.queryForList("SELECT station_id FROM station_monitor WHERE enabled=TRUE",String.class)) {
            try { scanner.scanLive(station); }
            catch(Exception ex) {
                log.warn("Alert scan failed for {}: {}",station,ex.toString());
                String error=ex.getClass().getSimpleName()+": "+ex.getMessage();
                jdbc.update("UPDATE station_monitor SET last_error=? WHERE station_id=?",error.substring(0,Math.min(512,error.length())),station);
            }
        }
    }
}
