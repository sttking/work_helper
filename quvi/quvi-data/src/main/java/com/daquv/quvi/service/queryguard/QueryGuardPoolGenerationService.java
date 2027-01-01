package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.repository.QueryGuardPoolGenerationRepository;
import com.daquv.quvi.entity.QueryGuardPoolGeneration;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 판정측 safe pool 이 바뀌었음을 인스턴스 사이에 알리는 연결별 세대 — 공유 DB 가 신호 통로다.
 *
 * <p>pool 을 바꾸는 커밋이 세대를 올리고({@link #bump}), 각 인스턴스는 폴링해 자기가 마지막으로 반영한 값
 * ({@link #markObserved})과 다른 연결을 찾아 다시 적재한다. 반영한 값은 인스턴스 로컬·휘발성이다 —
 * 재기동 후에는 모르는 값이라 한 번 더 적재하며, 이는 안전한 쪽이다.
 */
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardPoolGenerationService {

    private static final long NEVER_OBSERVED = -1L;

    private final QueryGuardPoolGenerationRepository repository;
    private final QueryGuardPoolGenerationRowCreator rowCreator;

    private final Map<Long, Long> observed = new ConcurrentHashMap<>();

    /**
     * 세대를 올린다 — <b>pool 을 바꾸는 트랜잭션 안에서</b> 불러야 변경과 신호가 같이 커밋되거나 같이
     * 사라진다. 트랜잭션이 없으면 자기 트랜잭션을 연다.
     */
    @Transactional
    public void bump(long dbConnectionId) {
        if (repository.increment(dbConnectionId) > 0) {
            return;
        }
        try {
            rowCreator.create(dbConnectionId);
        } catch (DataIntegrityViolationException raced) {
            // 다른 인스턴스가 먼저 만들었다 — 아래 UPDATE 가 그 행을 올린다.
        }
        repository.increment(dbConnectionId);
    }

    /** 행이 없으면 0 — 아직 한 번도 바뀐 적 없는 연결이다. */
    @Transactional(readOnly = true)
    public long current(long dbConnectionId) {
        return repository.findGeneration(dbConnectionId).orElse(0L);
    }

    /**
     * 이 인스턴스가 반영한 세대를 기록한다.
     *
     * @param generation pool 을 읽기 <b>전에</b> 읽은 값이어야 한다 — 읽는 사이에 올라간 세대를 반영한 것으로
     *                   적으면 그 변경을 영영 놓친다
     */
    public void markObserved(long dbConnectionId, long generation) {
        observed.put(dbConnectionId, generation);
    }

    /** DB 의 세대가 이 인스턴스가 반영한 값과 다른 연결 id → DB 의 세대. */
    @Transactional(readOnly = true)
    public Map<Long, Long> staleConnections() {
        Map<Long, Long> stale = new ConcurrentHashMap<>();
        List<QueryGuardPoolGeneration> rows = repository.findAll();
        for (QueryGuardPoolGeneration row : rows) {
            long seen = observed.getOrDefault(row.getDbConnectionId(), NEVER_OBSERVED);
            if (seen != row.getGeneration()) {
                stale.put(row.getDbConnectionId(), row.getGeneration());
            }
        }
        return stale;
    }
}
