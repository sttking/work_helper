package com.daquv.quviagent.apps;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.daquv.quviagent.apps.ReportConversions.Outcome;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 모든 보고서를 그 주인의 앱으로 옮기는 일회성 이관 — 운영자가 배포에서 한 번 돌린다. 보고서는 표에서 읽고 Data Endpoint 는 행으로
 * 쓰며 SQL 은 돌리지 않는다. 모델·도구·사람의 클릭이 없다.
 *
 * <p>불변식: 다시 돌려도 이미 옮긴 보고서는 건드리지 않고 아직 못 옮긴 것과 새로 생긴 것만 옮긴다. 보고서 한 건의 실패(예외 포함)가 다음
 * 건을 막지 않는다. 드라이런은 같은 판정을 하되 아무것도 쓰지 않는다. 한 사람의 보고서는 대시보드로 지정한 것이 먼저다.
 */
@Slf4j
@Service
public class ReportMigration {

    /** 한 번 돌린 결과 — 보고서 수가 아니라 줄 수로 센다. */
    public record Summary(int moved, int partly, int already, int skipped, int failed) {

        int total() {
            return moved + partly + already + skipped + failed;
        }
    }

    private final QuviReports reports;
    private final QuviDataEndpoints endpoints;
    private final ReportMoves moves;

    ReportMigration(QuviReports reports, QuviDataEndpoints endpoints, ReportMoves moves) {
        this.reports = reports;
        this.endpoints = endpoints;
        this.moves = moves;
    }

    /** @param dryRun 참이면 무엇을 옮길지와 못 옮길 까닭만 로그에 남기고 아무것도 쓰지 않는다 */
    public Summary run(boolean dryRun) {
        Map<String, List<QuviReports.Row>> byOwner = new LinkedHashMap<>();
        reports.all().forEach(row -> byOwner.computeIfAbsent(row.owner(), k -> new ArrayList<>()).add(row));
        int[] counts = new int[5];
        byOwner.forEach((owner, rows) -> {
            List<Loaded> loaded = new ArrayList<>();
            for (QuviReports.Row row : rows) {
                JsonNode data = null;
                try {
                    data = reports.definition(row.reportId());
                } catch (RuntimeException e) {
                    log.warn("[report-migration] report {} could not be read: {}", row.reportId(), e.toString());
                }
                loaded.add(new Loaded(row, data));
            }
            loaded.sort(Comparator.comparing((Loaded l) -> !(l.data != null && l.data.path("dashboard").asBoolean(false)))
                    .thenComparingLong(l -> l.row.reportId()));
            for (Loaded one : loaded) {
                ReportMoves.Line line = moveOne(owner, one, dryRun);
                counts[bucket(line)]++;
                log.info("[report-migration] {}", describe(line, owner, dryRun));
            }
        });
        Summary summary = new Summary(counts[0], counts[1], counts[2], counts[3], counts[4]);
        log.info("[report-migration] {}: {} report(s) — {} {}, {} partly, {} already moved, {} skipped, {} failed",
                dryRun ? "dry run, nothing written" : "run", summary.total(), summary.moved(),
                dryRun ? "would move" : "moved", summary.partly(), summary.already(), summary.skipped(),
                summary.failed());
        return summary;
    }

    private record Loaded(QuviReports.Row row, JsonNode data) {
    }

    private ReportMoves.Line moveOne(String owner, Loaded one, boolean dryRun) {
        long id = one.row.reportId();
        try {
            return moves.move(owner, id, one.data, reports, endpoints, dryRun);
        } catch (RuntimeException e) {
            log.warn("[report-migration] report {} stopped on an error: {}", id, e.toString());
            return moves.stopped(owner, id, "the move stopped on an error; nothing was kept", dryRun);
        }
    }

    private static int bucket(ReportMoves.Line line) {
        if (line.already()) {
            return 2;
        }
        return switch (line.outcome()) {
            case CONVERTED -> line.partly() ? 1 : 0;
            case SKIPPED -> 3;
            case FAILED -> 4;
        };
    }

    // 고객의 글(제목)은 로그에 옮기지 않는다 — 보고서 id 와 주인으로 가리킨다.
    private static String describe(ReportMoves.Line line, String owner, boolean dryRun) {
        String verdict = line.already() ? "ALREADY_MOVED"
                : line.outcome() == Outcome.CONVERTED
                        ? (dryRun ? (line.partly() ? "WOULD_MOVE_PARTLY" : "WOULD_MOVE") : (line.partly() ? "MOVED_PARTLY" : "MOVED"))
                        : line.outcome().name();
        StringBuilder out = new StringBuilder("report ").append(line.reportId()).append(" of ").append(owner).append(": ")
                .append(verdict);
        if (line.appId() != null) {
            out.append(" app=").append(line.appId());
        }
        if (line.reason() != null) {
            out.append(" reason=").append(line.reason());
        }
        line.leftOut().forEach(left -> out.append("\n    left out: ").append(left));
        return out.toString();
    }
}
