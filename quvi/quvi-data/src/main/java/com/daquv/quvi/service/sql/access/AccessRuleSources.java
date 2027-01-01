package com.daquv.quvi.service.sql.access;

import java.util.List;
import java.util.Set;

/**
 * Access Rule 조각의 subquery 가 짚은 테이블이 실행 대상과 같은 DB Source 에 있는가 — 셰이퍼는 이것을 모르고
 * 실행 자원 쪽이 답한다.
 *
 * <p>다른 소스면 그 소스에서 subquery 를 먼저 돌려 값으로 꽂는다(한 문장은 한 엔진에서만 돈다). 답할 재료가
 * 없는 경로는 {@link #SAME_SOURCE} 를 쓴다 — 종전처럼 조각을 실행 대상으로 그대로 보낸다.
 */
public interface AccessRuleSources {

    AccessRuleSources SAME_SOURCE = tables -> null;

    /**
     * @param tables subquery 하나(그 안의 중첩까지)가 짚은 테이블 이름, 쓰인 그대로
     * @return 실행 대상과 같은 소스면 {@code null}, 다른 소스 하나면 그 소스
     * @throws Refused 둘 이상의 소스에 걸치거나, 다른 소스의 semantic table 과 소속을 모르는 테이블이 섞였을 때
     */
    Foreign locate(Set<String> tables);

    /** 실행 대상이 아닌 DB Source 하나. */
    interface Foreign {

        /** 그 소스의 방언 — subquery 를 그 소스의 문법으로 다시 찍는다. */
        String dialect();

        /** 그 소스의 binding — subquery 의 이름을 이 소스의 semantic table 로만 푼다. */
        Long sourceId();

        /**
         * 그 소스에서 문장을 돌린다. 이 행은 사람에게 가지 않고 규칙의 값이 된다.
         *
         * @param sql        물리 이름으로 찍힌 문장. {@code {{변수}}} 를 담을 수 있다 — 채우거나 거부하는 것은
         *                   구현 몫이다(실행 대상과 같은 filler 게이트)
         * @param maxRows    이만큼 읽고 멈춘다. 호출자는 상한을 넘었는지 보려고 하나 더 달라고 한다
         * @throws Refused 돌리면 안 되는 문장이면(채울 수 없는 placeholder 등) — 사유가 거부 문장이 된다
         * @throws RuntimeException 못 돌렸으면 — 호출자가 규칙을 못 건 것으로 처리한다
         */
        List<Object[]> fetch(String sql, RequestAttributes attributes, int maxRows);
    }

    /** 그 subquery 를 값으로 옮길 수 없다. 메시지는 거부 사유로 쓰인다 — 소스의 정체도 값도 담지 않는다. */
    final class Refused extends RuntimeException {

        public Refused(String message) {
            super(message);
        }
    }
}
