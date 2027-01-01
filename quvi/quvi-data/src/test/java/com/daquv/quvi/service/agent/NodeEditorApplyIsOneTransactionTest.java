package com.daquv.quvi.service.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

/**
 * Purpose: invariant — node 편집의 저장(Apply)은 한 트랜잭션이다. {@code ensure} 가 없던 optional node 의 행을 만든 뒤 설명·도구 이름
 * 검증이 던지면 그 행도 함께 되돌아가야 한다. 트랜잭션이 없으면 거절된 요청이 꺼져 있던 node 를 기본 배선으로 켜 둔다.
 *
 * <p>전체 흐름은 테스트 전체가 한 트랜잭션인 통합 테스트로는 되돌림을 볼 수 없어, 저장 진입점이 트랜잭션을 든다는 구조로 잠근다.
 */
class NodeEditorApplyIsOneTransactionTest {

    @Test
    void applyCarriesItsOwnTransactionSoARefusedRequestRollsBackTheRowEnsureCreated() {
        Method apply = Arrays.stream(NodeEditorService.class.getDeclaredMethods())
                .filter(m -> m.getName().equals("apply"))
                .findFirst().orElseThrow();

        assertThat(apply.isAnnotationPresent(Transactional.class)).isTrue();
    }
}
