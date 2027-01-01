package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.repository.QueryGuardPoolGenerationRepository;
import com.daquv.quvi.entity.QueryGuardPoolGeneration;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 연결의 세대 행 최초 생성만 담당한다. 별도 bean 인 이유는 {@link QueryGuardSqlRowCreator} 와 같다 — 동시 INSERT 의
 * 패자가 맞는 UNIQUE 위반을 pool 을 바꾸는 트랜잭션 안에서 맞으면 그 트랜잭션이 rollback-only 가 된다.
 *
 * <p>계약: 경쟁에 지면 {@link DataIntegrityViolationException} 을 던진다 — 호출자가 흡수한다.
 */
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardPoolGenerationRowCreator {

    private final QueryGuardPoolGenerationRepository repository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void create(long dbConnectionId) {
        repository.saveAndFlush(QueryGuardPoolGeneration.builder().dbConnectionId(dbConnectionId).generation(0L).build());
    }
}
