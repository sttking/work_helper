package com.daquv.quvi.service.sl;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.transaction.annotation.Transactional;

/**
 * Purpose: incident — 2026-10-14 quvi-test: DB 가 느려진 사이 Semantic Layer 화면의 참조 수 조회가
 * SQL 분석 내내 읽기 전용 트랜잭션으로 커넥션을 쥐어(60초 초과 17건) 커넥션 풀이 바닥나고, 모든 요청이
 * 커넥션을 기다렸다.
 *
 * <p>잠그는 주장: 참조 수 계산은 바깥 트랜잭션 없이 돈다 — 커넥션은 각 읽기 동안만 쓰고, SQL 분석
 * 동안에는 쥐지 않는다.
 */
class ReferenceGraphTransactionBoundaryTest {

    @Test
    @DisplayName("참조 수 계산 경로(서비스 진입점·계산 본체)에 @Transactional 이 없다")
    void referenceCountsRunOutsideTransaction() throws Exception {
        Method entry = SemanticLayerService.class.getMethod("getReferenceGraph", Long.class);
        Method body = SlCascadeService.class.getDeclaredMethod("computeReferenceGraph", Long.class);

        assertThat(AnnotatedElementUtils.hasAnnotation(entry, Transactional.class)).isFalse();
        assertThat(AnnotatedElementUtils.hasAnnotation(SemanticLayerService.class, Transactional.class)).isFalse();
        assertThat(AnnotatedElementUtils.hasAnnotation(body, Transactional.class)).isFalse();
        assertThat(AnnotatedElementUtils.hasAnnotation(SlCascadeService.class, Transactional.class)).isFalse();
    }
}
