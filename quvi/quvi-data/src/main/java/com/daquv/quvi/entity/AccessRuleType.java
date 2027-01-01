package com.daquv.quvi.entity;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * 권한 셰이핑 규칙의 종류. 앞 셋은 FROM 의 source 한 자리를 다시 쓰고, {@link #DENY} 만 다시 쓰지
 * 않고 거부한다.
 *
 * <ul>
 *   <li>{@link #WHERE}: 술어 셰이핑. semantic table 참조를 술어가 적용된 인라인 뷰로 치환.</li>
 *   <li>{@link #RELATION}: 관계형 형태 셰이핑. semantic table 참조를 {@code table(p1, p2)} 함수형으로
 *       재작성하는 물리 주소(파라미터 뷰/테이블 함수). 항상 mandatory.</li>
 *   <li>{@link #COLUMN}: 투영 제한(CLS). 같은 인라인 뷰의 {@code SELECT} 목록을 채운다
 *       ({@code (SELECT {{cols}} FROM t) t}). 항상 mandatory.</li>
 *   <li>{@link #DENY}: 테이블 거부. source 를 다시 쓰지 않고, Request Attribute 조건이 참이 아니면 그 semantic table 을
 *       짚은 질의 자체를 거부한다. 조건에 <b>컬럼을 쓸 수 없다</b> — 답이 SQL 을 쓰기 전에 나와야 하므로
 *       DB 에 물어볼 수 없다. {@code applied_rules} 에 오르지 않고, 항상 mandatory.</li>
 * </ul>
 */
public enum AccessRuleType {
    WHERE,
    RELATION,
    COLUMN,
    DENY;

    /** manifest·export 에서 semantic table 의 규칙 목록이 실리는 키. */
    public static final String MANIFEST_KEY = "access_rules";

    /**
     * domain 이 {@code rls} 로 불리던 시절의 키. 고객이 보관한 export 파일이 이 이름을 싣고 있어
     * 읽기에서만 받아 준다 — 쓰기는 {@link #MANIFEST_KEY} 로만 한다.
     */
    public static final String LEGACY_MANIFEST_KEY = "rls";

    /** semantic table map 에서 규칙 목록을 꺼낸다. 새 키가 없으면 옛 키를 본다. 목록이 아니면 null. */
    public static List<?> rulesOf(Map<?, ?> model) {
        if (model == null) {
            return null;
        }
        Object rules = model.get(MANIFEST_KEY);
        if (rules == null) {
            rules = model.get(LEGACY_MANIFEST_KEY);
        }
        return rules instanceof List<?> list ? list : null;
    }

    /**
     * 화면 저장·가져오기가 받은 rule type 을 읽는다. 빈 값은 WHERE(type 을 싣지 않던 옛 폼·export),
     * 모르는 값은 empty 다 — 호출자가 거부한다.
     *
     * <p>모르는 값을 WHERE 로 강등하면 안 된다. 강등은 조용하고, 강등된 규칙은 {@code applied=true} 로
     * 성공한 것처럼 보인다 — 열람 컬럼 목록이 {@code WHERE ({{cols}})} 로 주입돼도 셰이핑은 통과한다.
     */
    public static Optional<AccessRuleType> parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.of(WHERE);
        }
        try {
            return Optional.of(valueOf(raw.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** manifest({@code model.access_rules[].type})·JSON 직렬화에 쓰는 소문자 토큰. */
    public String token() {
        return name().toLowerCase(Locale.ROOT);
    }
}
