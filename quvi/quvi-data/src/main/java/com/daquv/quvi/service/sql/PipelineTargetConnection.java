package com.daquv.quvi.service.sql;

import com.daquv.quvi.entity.DbSource;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * Pipeline 의 적재가 대상 DB Source 에 닿는 하나뿐인 입구 — 그 DB Source 의 계정으로, 그 풀에서. 이 입구로 나가는 문장은 승인된
 * 정의의 이름·type 으로 Pipeline 적재가 조립한 것뿐이다: 사람·에이전트가 쓴 문장은 {@link SqlExecutor} 로 간다.
 *
 * <p>만들기·적재·바꿔 끼우기는 여러 문장을 한 연결·한 트랜잭션에 묶어야 해서 {@link SqlExecutor} 를 지나지 못한다. 그래서 이 입구는
 * 판정이 아니라 {@link Exemption} 만 받는다 — 판정은 문장 하나를 덮는데, 여기서 나가는 것은 연결 위의 여러 문장이다.
 *
 * <p>함정 — 이것을 Pipeline 밖에서 부르지 말 것. 후처리·Query Guard·쓰기 승인(SX-C6)을 거치지 않는 길이다; 사람 없이 써도 되는
 * 근거는 사람이 승인한 정의(DP-I1)뿐이다. 표를 훑는 읽기는 이 입구가 아니라 판정을 받고 {@link SqlExecutor} 로 보낸다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PipelineTargetConnection {

    private final JdbcTemplateResolver resolver;

    public <T> T inTarget(DbSource target, Exemption exemption, ConnectionCallback<T> action) {
        Objects.requireNonNull(exemption, "Pipeline 의 대상에 나가는 문장은 면제 이유를 함께 낸다.");
        log.debug("[pipeline-target] connectionId={}, clearance={}", target.getId(), exemption.grounds());
        return resolver.getJdbcTemplateByConnection(target).execute(action);
    }
}
