package com.daquv.quvi.service.queryguard;

import java.time.LocalDateTime;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.QueryGuardSqlRepository;
import com.daquv.quvi.repository.QueryGuardStateChangeRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.entity.QueryGuardStateChange;
import com.daquv.quvi.entity.QueryGuardStateChangeReason;

import lombok.RequiredArgsConstructor;

/**
 * Query Guard SQL 행의 최초 생성만 담당한다 — 행·본문·최초 전이를 한 tx 로 묶는다.
 *
 * <p><b>why 별도 bean</b>: 유니크 경쟁의 패자는 {@link DataIntegrityViolationException} 을 맞는데,
 * 그것을 <b>삽입과 같은 tx 안에서</b> 잡아 재조회하면 이미 rollback-only 인 tx 를 계속 쓰는 것이라
 * 경계 커밋이 {@code UnexpectedRollbackException} 으로 터진다 — 경쟁을 무해하게 만들려던 처리가
 * 정작 경쟁이 났을 때 실패한다. 삽입만 별도 tx 로 떼어 예외를 <b>밖으로</b> 내보내면 이 tx 는 깨끗이
 * 롤백되고, 호출자는 자기 tx 에서 승자의 행을 다시 읽을 수 있다. 자기 호출(self-invocation)은 프록시를
 * 지나지 않아 새 tx 가 열리지 않으므로 같은 클래스의 메서드로는 이 분리를 만들 수 없다.
 *
 * <p><b>계약</b>: 경쟁에 지면 {@link DataIntegrityViolationException} 을 던진다 — 호출자가 흡수한다.
 */
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardSqlRowCreator {

    private final QueryGuardSqlRepository sqlRepository;
    private final QueryGuardStateChangeRepository stateChangeRepository;
    private final TextStoreService textStoreService;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public QueryGuardSql create(long dbConnectionId, String physicalSql, String hash,
                          QueryGuardSqlState initialState, QueryGuardStateChangeReason reason) {
        LocalDateTime now = LocalDateTime.now();
        // saveAndFlush — 충돌을 이 메서드 안에서 확정시켜야 호출자가 받는 예외 타입이 흔들리지 않는다.
        QueryGuardSql created = sqlRepository.saveAndFlush(QueryGuardSql.builder()
                .dbConnectionId(dbConnectionId).sqlHash(hash)
                .state(initialState).stateChangedAt(now).createdAt(now).build());
        textStoreService.write(TextStoreEntityType.YAJA_SQL,
                String.valueOf(created.getId()), QueryGuardSqlLifecycleService.FIELD_SQL, physicalSql);
        stateChangeRepository.save(QueryGuardStateChange.builder()
                .sqlId(created.getId()).changedAt(now)
                .fromState(null).toState(initialState).reason(reason)
                .build());
        return created;
    }
}
