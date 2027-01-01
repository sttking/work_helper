package com.daquv.quvi.service.sl.expr;

import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.branch.PrSelectionMatcher;
import com.daquv.quvi.util.Hashes;

/**
 * expr identity 의 고정폭 표현 — {@code quvi_semantic_expression.expr_fingerprint} /
 * {@code quvi_semantic_join.expr_fingerprint} 에 저장되고 {@code unique (version_id,
 * expr_fingerprint)} 가 그 위에 걸린다.
 *
 * <p><b>계약: {@link SemanticIdentityHelper#normalizeExpr} 를 통과시킨 뒤 지문화한다.</b> 이 순서를
 * 바꾸거나 정규화를 빼면 저장 제약이 잡는 중복과 복사가 접는 중복이 갈라져, 복사는 병합하는데 제약은
 * 통과시키는(또는 그 반대) 상태가 된다. 지문은 identity 판정을 바꾸지 않고 폭만 바꾸는 자리다.
 *
 * <p><b>{@link PrSelectionMatcher#tokenOf} 와 다른 지문이다 — 갈아 끼우지 말 것.</b> 저쪽은 PR 선택
 * 항목의 대조 토큰이고 <b>정규화하지 않는 것이 결정</b>이다: 바깥 공백만 다른 두 expression
 * 은 운영자가 PR 에서 따로 고를 수 있는 서로 다른 항목이라, 정규화하면 하나를 골랐을 때 둘 다
 * 반영된다. 여기는 반대로 그 둘이 같은 행이어야 하는 자리다. 두 지문의 규칙이 다른 것은 의도다.
 *
 * <p>expr 이 없거나 공백뿐인 행은 identity 가 없어 지문도 없다({@code null}). 그런 행은 version 복사의
 * 대상이 아니고 unique 제약도 걸리지 않는다.
 */
public final class SlExprFingerprint {

    private SlExprFingerprint() {}

    /** 저장 컬럼 폭. SHA-256 hex = 64자 고정 ASCII. */
    public static final int WIDTH = 64;

    public static String of(String expr) {
        String normalized = SemanticIdentityHelper.normalizeExpr(expr);
        if (normalized == null) return null;
        return Hashes.sha256Hex(normalized);
    }
}
