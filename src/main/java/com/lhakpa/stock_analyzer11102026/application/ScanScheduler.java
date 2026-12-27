package com.lhakpa.stock_analyzer11102026.application;

import com.lhakpa.stock_analyzer11102026.config.ScanProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Triggers the daily scan after the US regular session. Cron + zone are configurable
 * ({@code app.scan.cron}, {@code app.scan.timezone}); weekends are skipped explicitly.
 * Market-holiday awareness is a documented Phase 6 item — a holiday scan simply finds
 * stale bars, which the data-quality layer flags rather than hides.
 */
public class ScanScheduler {

    private static final Logger log = LoggerFactory.getLogger(ScanScheduler.class);

    private final ScanService scanService;
    private final ScanProperties props;

    public ScanScheduler(ScanService scanService, ScanProperties props) {
        this.scanService = scanService;
        this.props = props;
    }

    @Scheduled(cron = "${app.scan.cron}", zone = "${app.scan.timezone}")
    public void scheduledScan() {
        if (!props.isEnabled()) {
            return;
        }
        LocalDate today = LocalDate.now(ZoneId.of(props.getTimezone()));
        if (today.getDayOfWeek() == DayOfWeek.SATURDAY || today.getDayOfWeek() == DayOfWeek.SUNDAY) {
            log.debug("skipping scan on weekend {}", today);
            return;
        }
        try {
            scanService.scan("SCHEDULED");
        } catch (ScanService.ScanInProgressException e) {
            log.info("skipping scheduled scan: another scan is already running");
        } catch (RuntimeException e) {
            log.error("scheduled scan failed", e);
        }
    }
}
