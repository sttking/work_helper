package com.daquv.quvi.service.sql.access;

import java.util.List;
import java.util.Set;

/**
 * 권한 셰이핑 1회의 결과.
 *
 * <p>세 상태만 있다: {@code applied}(sql = 셰이핑본) · {@code rejected}(sql = null, 실행 금지) ·
 * 둘 다 false(sql = 원본 그대로). 거부는 셋으로 갈린다 — 규칙을 걸 수 없는 것(운영자 몫),
 * 질의가 권한 밖 컬럼을 짚은 것({@code deniedColumns}, 질의를 고치면 풀린다), 그리고 이 요청자에게
 * 그 semantic table 이 닫힌 것({@code tableDenied}, 질의를 고쳐도 그 semantic table 로는 안 풀린다).
 *
 * <p>거부를 예외가 아니라 값으로 돌려주는 이유: 거부 시 무엇을 하는지가 표면마다 다르다 —
 * 에이전트는 자기교정할 수 있게 tool 응답으로 되돌려야 하고, 화면 경로는 그대로 에러여야 한다.
 */
public record AccessShaping(String sql, boolean applied, boolean rejected, String reason,
        List<AccessShaper.AppliedRule> rules, List<String> placeholders,
        Set<String> distortionContexts, List<String> deniedColumns, boolean tableDenied,
        List<AccessShaper.KnownColumnList> knownColumnLists) {

    public AccessShaping {
        rules = rules != null ? List.copyOf(rules) : List.of();
        placeholders = placeholders != null ? List.copyOf(placeholders) : List.of();
        distortionContexts = distortionContexts != null ? Set.copyOf(distortionContexts) : Set.of();
        deniedColumns = deniedColumns != null ? List.copyOf(deniedColumns) : List.of();
        knownColumnLists = knownColumnLists != null ? List.copyOf(knownColumnLists) : List.of();
    }

    public static AccessShaping notApplied(String sql) {
        return new AccessShaping(sql, false, false, null, List.of(), List.of(), Set.of(), List.of(),
                false, List.of());
    }

    public static AccessShaping shaped(String sql, List<AccessShaper.AppliedRule> rules,
            List<AccessShaper.KnownColumnList> knownColumnLists, List<String> placeholders,
            Set<String> distortionContexts) {
        return new AccessShaping(sql, true, false, null, rules, placeholders, distortionContexts,
                List.of(), false, knownColumnLists);
    }

    public static AccessShaping rejected(String reason) {
        return new AccessShaping(null, false, true, reason, List.of(), List.of(), Set.of(), List.of(),
                false, List.of());
    }

    /**
     * 거부이되 원인이 {@code deny} 규칙이다 — 이 요청자에게 그 semantic table 이 닫혀 있다.
     *
     * <p>응답 등급은 열 권한 거부와 같고(정책 응답이지 도구 실패가 아니다), <b>막힌 이름은 어디에도
     * 싣지 않는다</b> — 사유 문구는 고정이고 {@code deniedColumns} 도 비어 있다.
     */
    public static AccessShaping tableDenied(String reason) {
        return new AccessShaping(null, false, true, reason, List.of(), List.of(), Set.of(), List.of(),
                true, List.of());
    }

    /**
     * 거부이되 원인이 규칙이 아니라 질의다 — 본문이 열람 권한 밖 컬럼을 짚었다.
     * {@code deniedColumns} 가 비어 있지 않은 것이 두 거부를 가르는 표식이다.
     */
    public static AccessShaping columnDenied(String reason, List<String> deniedColumns) {
        return new AccessShaping(null, false, true, reason, List.of(), List.of(), Set.of(),
                deniedColumns, false, List.of());
    }

    /** 실행에 쓸 SQL — 셰이핑이 걸렸으면 셰이핑본, 아니면 원본. 거부면 호출자가 먼저 걸러야 한다. */
    public String sqlToExecute(String original) {
        return applied && sql != null && !sql.isBlank() ? sql : original;
    }
}
