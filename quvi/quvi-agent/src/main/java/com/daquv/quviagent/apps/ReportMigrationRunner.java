package com.daquv.quviagent.apps;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.coordination.LeaseService;

import lombok.extern.slf4j.Slf4j;

/**
 * 운영자가 {@code quvi.agent.report-migration} 을 {@code dry-run} 이나 {@code run} 으로 두고 띄우면 그 한 번 보고서 이관을 돈다 —
 * 기동을 막지 않도록 따로 돈다. 값이 없거나 {@code off} 면 아무것도 하지 않는다. 끝난 뒤 값을 지우는 것은 운영자의 일이다: 다시 띄워도 이미
 * 옮긴 보고서는 그대로이고 새로 생긴 것만 옮겨진다.
 */
@Slf4j
@Component
class ReportMigrationRunner implements ApplicationRunner {

    private static final String LEASE = "report-migration";
    private static final long LEASE_SECONDS = 6 * 3600;

    private final ReportMigration migration;
    private final ObjectProvider<LeaseService> leases;
    private final String mode;

    ReportMigrationRunner(ReportMigration migration, ObjectProvider<LeaseService> leases,
                          @Value("${quvi.agent.report-migration:off}") String mode) {
        this.migration = migration;
        this.leases = leases;
        this.mode = mode == null ? "off" : mode.strip().toLowerCase();
    }

    @Override
    public void run(ApplicationArguments args) {
        if (mode.equals("off") || mode.isEmpty()) {
            return;
        }
        if (!mode.equals("dry-run") && !mode.equals("run")) {
            log.warn("[report-migration] '{}' is not dry-run, run or off — nothing is moved", mode);
            return;
        }
        Thread worker = new Thread(this::start, "report-migration");
        worker.setDaemon(true);
        worker.start();
    }

    void start() {
        boolean dryRun = mode.equals("dry-run");
        LeaseService lease = leases.getIfAvailable();
        if (lease == null) {
            migration.run(dryRun);
        } else if (!lease.runExclusive(LEASE, LEASE_SECONDS, () -> migration.run(dryRun))) {
            log.info("[report-migration] another instance is running it");
        }
    }
}
