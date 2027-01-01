package com.daquv.quvi.service.report;

import com.daquv.quvi.repository.ReportShareTargetRepository;
import com.daquv.quvi.util.InListChunks;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 지정 공유({@code ReportVisibility.USERS})의 받는 사람 — 보고서·계정마다 한 행. 목록은 고른 순서다.
 */
@Service
@RequiredArgsConstructor
public class ReportShareTargets {

    private final ReportShareTargetRepository repository;

    @Transactional(readOnly = true)
    public List<String> read(Long reportId) {
        return repository.findUserIds(reportId);
    }

    /** 여러 보고서를 한 번에 — 목록 판정이 보고서 수만큼 왕복하지 않게. 없는 보고서는 빈 목록이다. */
    @Transactional(readOnly = true)
    public Map<Long, List<String>> readAll(List<Long> reportIds) {
        if (reportIds.isEmpty()) return Map.of();
        Map<Long, List<String>> out = new LinkedHashMap<>();
        for (Long id : reportIds) {
            out.put(id, new ArrayList<>());
        }
        for (Object[] pair : InListChunks.query(new LinkedHashSet<>(reportIds), repository::findPairs)) {
            out.get((Long) pair[0]).add((String) pair[1]);
        }
        return out;
    }

    /** 받는 사람을 {@code userIds} 로 바꾼다. */
    @Transactional
    public void write(Long reportId, List<String> userIds) {
        repository.deleteByReportId(reportId);
        int order = 0;
        for (String userId : new LinkedHashSet<>(userIds)) {
            repository.insert(reportId, userId, order++);
        }
    }

    /** {@code userIds} 중 아직 받는 사람이 아닌 계정을 끝에 더한다 — 있던 행은 건드리지 않는다. */
    @Transactional
    public void add(Long reportId, List<String> userIds) {
        int order = repository.lastSortOrder(reportId);
        for (String userId : new LinkedHashSet<>(userIds)) {
            order += repository.insertIfAbsent(reportId, userId, order + 1);
        }
    }

    @Transactional
    public void clear(Long reportId) {
        repository.deleteByReportId(reportId);
    }

    /** 이 계정을 받는 사람으로 둔 보고서 — Universe 를 가리지 않는다. */
    @Transactional(readOnly = true)
    public List<Long> reportsSharedWith(String userId) {
        return repository.findPairsByUserId(userId).stream()
                .filter(pair -> userId.equals(pair[1]))
                .map(pair -> (Long) pair[0])
                .toList();
    }

    @Transactional
    public void remove(Long reportId, String userId) {
        repository.delete(reportId, userId);
    }
}
