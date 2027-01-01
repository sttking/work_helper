package com.daquv.quvi.service.eval;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Eval Case 등록의 공개 진입점은 모두 자기 트랜잭션을 든다. 한 진입점이 빠지면 다른 빈이 그것으로 부를 때 행 저장·
 * display_no 잠금·text_store 쓰기가 각자 따로 커밋돼 중간 실패가 질문·Gold SQL 없는 행을 남긴다.
 */
class TestCrudRegistrationEntryPointsAreTransactionalTest {

    @Test
    void everyPublicRegistrationEntryPointCarriesItsOwnTransaction() {
        List<Method> entryPoints = Arrays.stream(EvalCrudService.class.getDeclaredMethods())
                .filter(m -> Modifier.isPublic(m.getModifiers()))
                .filter(m -> m.getName().equals("addEvalCases") || m.getName().equals("importEvalCases"))
                .toList();

        assertThat(entryPoints).hasSizeGreaterThanOrEqualTo(3);
        assertThat(entryPoints).allSatisfy(m ->
                assertThat(m.isAnnotationPresent(Transactional.class)).as(m.toString()).isTrue());
    }
}
