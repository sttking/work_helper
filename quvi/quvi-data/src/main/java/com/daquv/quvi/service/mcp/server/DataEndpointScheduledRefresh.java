package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.dto.report.WatermarkTarget;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.report.RefreshPolicyStore;
import com.daquv.quvi.service.report.RefreshSourceSlots;
import com.daquv.quvi.service.report.ReportWatermarkProbe;
import com.daquv.quvi.service.report.ReportWatermarkSuggester;
import com.daquv.quvi.util.ProductZone;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 옮긴 앱의 예약 갱신({@code snapshot: "scheduled"})이 지키는 보고서 자동 갱신의 규칙 — 배포의 시간 창, 실행 좌표마다의 동시 실행 상한(보고서의
 * 자동 갱신과 같은 셈), 감시 대상의 watermark. 같은 앱의 겹침은 트리거 쪽이 막는다.
 */
@Component
public class DataEndpointScheduledRefresh {

    private final RefreshPolicyStore policyStore;
    private final RefreshSourceSlots slots;
    private final ReportWatermarkSuggester suggester;
    private final ReportWatermarkProbe probe;
    private final Clock clock;

    @Autowired
    public DataEndpointScheduledRefresh(RefreshPolicyStore policyStore, RefreshSourceSlots slots,
                                        ReportWatermarkSuggester suggester, ReportWatermarkProbe probe) {
        this(policyStore, slots, suggester, probe, Clock.systemDefaultZone());
    }

    DataEndpointScheduledRefresh(RefreshPolicyStore policyStore, RefreshSourceSlots slots,
                                 ReportWatermarkSuggester suggester, ReportWatermarkProbe probe, Clock clock) {
        this.policyStore = policyStore;
        this.slots = slots;
        this.suggester = suggester;
        this.probe = probe;
        this.clock = clock;
    }

    /** 지금이 배포의 창 밖이면 그 까닭, 안이면 null. */
    String outsideWindow() {
        LocalDateTime now = ProductZone.fromServerClock(LocalDateTime.now(clock), clock.getZone());
        if (policyStore.withinWindow(now.toLocalTime())) {
            return null;
        }
        return "outside the hours this deployment runs background refreshes (" + policyStore.windowInEffect()
                + ", Asia/Seoul)";
    }

    /** 그 좌표의 슬롯 하나 — 상한이 찼으면 빈 값. 잡은 것은 닫아 놓는다. */
    Optional<Slot> reserve(DbSource source) {
        List<Long> ids = List.of(source.getId());
        return slots.tryReserve(ids) ? Optional.of(() -> slots.release(ids)) : Optional.empty();
    }

    String busy() {
        return "its DB Source is already running " + policyStore.maxConcurrent()
                + " background refreshes, this deployment's limit";
    }

    interface Slot extends AutoCloseable {
        @Override
        void close();
    }

    /**
     * 그 SQL 이 읽는 감시 대상의 watermark — 식은 Semantic Layer 에서 지금 다시 끌어낸다. 이 SQL 이 감시 대상을 하나도 읽지 않으면 null 이다:
     * 그 endpoint 는 감시 없이 예약마다 돈다.
     *
     * @param watched 감시 대상 테이블 — 보고서에 저장된 이름 그대로(한정자 포함 또는 벗은 이름)
     * @throws IllegalArgumentException 감시 대상의 이름이 단일 문장 규약을 벗어날 때
     * @throws ReportWatermarkProbe.Failure 측정이 실패할 때 — "변경 없음"으로 접지 않는다
     */
    String watermark(Long universeId, String sql, DbSource source, List<String> watched, String workflowId,
                     String userId) {
        List<WatermarkTarget> targets = new ArrayList<>();
        for (ReportWatermarkSuggester.Candidate candidate : suggester.candidates(universeId, sql, source)) {
            if (watched.stream().anyMatch(name -> sameTable(name, candidate.qualifiedTable()))) {
                targets.add(new WatermarkTarget(candidate.qualifiedTable(), candidate.expression(), source.getId()));
            }
        }
        if (targets.isEmpty()) {
            return null;
        }
        return probe.measureTargets(targets, List.of(source), workflowId, userId).fingerprint();
    }

    // 보고서는 SQL 에 적힌 한정 이름으로 저장했고, 후보는 그것이 없으면 Semantic Layer 의 schema 로 한정한다 — 한쪽만 한정됐으면 벗은 이름으로 맞춘다.
    static boolean sameTable(String watched, String candidate) {
        String a = clean(watched);
        String b = clean(candidate);
        if (a.equals(b)) {
            return true;
        }
        if (a.indexOf('.') >= 0 && b.indexOf('.') >= 0) {
            return false;
        }
        return bare(a).equals(bare(b));
    }

    private static String clean(String name) {
        return name.replace("`", "").replace("\"", "").replace("[", "").replace("]", "").strip()
                .toLowerCase(Locale.ROOT);
    }

    private static String bare(String name) {
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(dot + 1) : name;
    }
}
