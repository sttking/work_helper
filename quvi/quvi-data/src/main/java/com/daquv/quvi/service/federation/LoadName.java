package com.daquv.quvi.service.federation;

import java.util.Locale;
import java.util.Set;
import java.util.LinkedHashSet;

/**
 * 적재 이름 유도 — <b>참조 semantic table 이름에서만</b> 나온다.
 *
 * <p>물리 테이블명도 소스를 가리키는 이름도 들어가지 않는다. 적재명은 적재 직후 agent 에게 노출되고
 * agent 가 그 이름으로 조립 SQL 을 쓰므로, 여기에 물리가 새면 스키마 노출 단계에서 가린 것이 적재
 * 단계에서 도로 드러난다.
 *
 * <p><b>적재명은 semantic table 과 다른 이름공간에 산다</b> — 유도 원천은 semantic table 이름 그대로인데 결과에
 * 접두사가 붙어 둘이 겹치지 않는다. 겹쳐 두면 같은 semantic table 을 조건 달리해 다시 추출하려는 문장과
 * 적재본을 조립하는 문장이 글자까지 같아지고, 조립 판정이 어느 하나를 고르면 다른 하나는 에러 없이
 * 틀린 결과를 낸다. 접두사 문자열은 agent 와의 계약이 아니다 — agent 는 적재 응답이 준 이름을 쓸 뿐
 * 이 규칙을 알지 못한다.
 *
 * <p>함정: {@link #looksLoaded} 는 정의하지 않은 적재 표를 읽는 문장을 알아보는 근거다 — 저장 경로와 질의 agent 가 이것으로
 * turn 밖에서 돌지 않는 문장을 거른다. 문장을 나눌지는 이 이름으로 정하지 않는다: 조각이 읽는 source 와 조합 문장이 부르는
 * 함수로 정한다.
 *
 * <p>유일성은 semantic table 이름이 이미 version 안에서 유일하다는 데서 온다 — 순번은 <b>같은 semantic table 을 두 번
 * 추출한 경우</b>에만 붙는다(소스 한정자로 충돌을 푸는 단계가 없다).
 */
public final class LoadName {

    private LoadName() {
    }

    // 소스마다 달라지지 않는다 — 소스의 정체도 개수도 말하지 않으므로 소스 한정자가 아니다.
    public static final String PREFIX = "federation_";

    private static final String FALLBACK = "t";

    /** 적재 이름의 꼴인가 — 적재 표는 그것을 만든 turn 의 substrate 에만 있어, 그 밖에서 읽는 문장은 돌지 않는다. */
    public static boolean looksLoaded(String name) {
        return name != null && name.toLowerCase(Locale.ROOT).startsWith(PREFIX);
    }

    /**
     * @param semanticTableName 첫 FROM semantic table 의 논리 이름
     * @param taken     이 Query Scope 에서 이미 쓰인 적재명 (대소문자 무시로 대조한다)
     * @param reserved  이 version 이 이미 쓰는 이름 — semantic table 논리명과 물리 테이블명 <b>둘 다</b>.
     *                  참조 이름을 semantic table 로 되돌리는 색인이 두 키를 같이 잡으므로, 한쪽만 피하면
     *                  다른 쪽으로 같은 모호성이 돌아온다
     * @return 식별자로 쓸 수 있게 정규화하고 접두사를 단 이름. 이미 쓰인 이름이면 순번을 붙인다
     */
    public static String derive(String semanticTableName, Set<String> taken, Set<String> reserved) {
        String base = PREFIX + normalize(semanticTableName);
        Set<String> avoid = lower(taken, reserved);
        if (avoid.isEmpty() || !avoid.contains(base.toLowerCase(Locale.ROOT))) {
            return base;
        }
        for (int seq = 2; ; seq++) {
            String candidate = base + "_" + seq;
            if (!avoid.contains(candidate.toLowerCase(Locale.ROOT))) {
                return candidate;
            }
        }
    }

    /**
     * 식별자로 못 쓰는 글자만 {@code _} 로 바꾼다 — 한글처럼 식별자로 쓸 수 있는 글자는 그대로 둔다.
     * 이름을 라틴 문자로 옮기면 그건 정규화가 아니라 개명이고, agent 가 스키마에서 본 이름과 어긋난다.
     *
     * <p>숫자로 시작하는 이름을 따로 손보지 않는다 — 접두사가 앞에 붙어 식별자 시작은 이미 안전하다.
     */
    private static String normalize(String semanticTableName) {
        if (semanticTableName == null || semanticTableName.isBlank()) {
            return FALLBACK;
        }
        StringBuilder sb = new StringBuilder(semanticTableName.length());
        for (char c : semanticTableName.trim().toCharArray()) {
            sb.append(Character.isLetterOrDigit(c) || c == '_' ? c : '_');
        }
        String out = sb.toString();
        if (out.isBlank() || out.chars().allMatch(c -> c == '_')) {
            return FALLBACK;
        }
        return out;
    }

    @SafeVarargs
    private static Set<String> lower(Set<String>... nameSets) {
        Set<String> out = new LinkedHashSet<>();
        for (Set<String> names : nameSets) {
            if (names == null) {
                continue;
            }
            for (String n : names) {
                if (n != null) {
                    out.add(n.toLowerCase(Locale.ROOT));
                }
            }
        }
        return out;
    }
}
