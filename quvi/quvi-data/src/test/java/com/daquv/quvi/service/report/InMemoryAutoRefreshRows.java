package com.daquv.quvi.service.report;

import com.daquv.quvi.entity.ReportAutoRefresh;
import com.daquv.quvi.repository.ReportAutoRefreshRepository;
import org.springframework.data.domain.Pageable;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentSkipListMap;

/** 자동 갱신 행의 메모리 저장소 — 서비스 단위 테스트가 DB 없이 {@link RefreshPolicyStore} 를 쓰도록. */
class InMemoryAutoRefreshRows implements ReportAutoRefreshRepository {

    private final Map<Long, ReportAutoRefresh> rows = new ConcurrentSkipListMap<>();

    /** 켜면 모든 읽기가 던진다 — 조회 장애를 흉내 낸다. */
    volatile boolean readsFail;

    @Override
    public Optional<ReportAutoRefresh> findByReportId(Long reportId) {
        failIfAsked();
        return Optional.ofNullable(rows.get(reportId));
    }

    @Override
    public Optional<ReportAutoRefresh> lockByReportId(Long reportId) {
        return findByReportId(reportId);
    }

    @Override
    public List<ReportAutoRefresh> findByReportIdIn(Collection<Long> reportIds) {
        failIfAsked();
        return reportIds.stream().map(rows::get).filter(r -> r != null).toList();
    }

    @Override
    public List<Long> findEnabledReportIdsAfter(Long after, Pageable page) {
        failIfAsked();
        return rows.values().stream()
                .filter(r -> r.isEnabled() && r.getReportId() > after)
                .map(ReportAutoRefresh::getReportId)
                .limit(page.getPageSize()).toList();
    }

    @Override
    public ReportAutoRefresh save(ReportAutoRefresh row) {
        rows.put(row.getReportId(), row);
        return row;
    }

    @Override
    public int deleteByReportId(Long reportId) {
        return rows.remove(reportId) == null ? 0 : 1;
    }

    boolean isEmpty() {
        return rows.isEmpty();
    }

    private void failIfAsked() {
        if (readsFail) throw new IllegalStateException("connection pool exhausted");
    }
}
