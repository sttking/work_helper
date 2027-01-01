package com.daquv.quvi.service.sl.expr;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * SL expression/join 의 신원(identity) 비교용 SQL 정규화 유틸.
 *
 * <p>배경: operator tool 의 editExpression/editJoin(+delete) 는 대상 expression/join 을 전체 SQL 본문
 * (expr)으로 식별한다 ({@code EditExpressionArgs} "identity = expr"). 그런데 그 전문은
 * LLM 이 JSON 라운드트립으로 verbatim 재현하기 가장 어려운 산출물이라(들여쓰기 재정렬·줄바꿈
 * 합치기·trailing space 가감), byte-exact 매칭은 whitespace-drift 하나로 PRECONDITION_NOT_MET 을
 * 반복 유발했다. 그래서 신원 매칭을 byte-exact → 정규화(공백 비의존)로 바꾼다.
 *
 * <p>정규화 규칙 (보수적):
 * <ul>
 *   <li>문자열 리터럴 <b>밖</b>의 모든 공백문자(space/tab/newline/CR)를 제거. 작은따옴표('),
 *       큰따옴표(") 리터럴 <b>내부</b> 공백은 보존(quote-state 추적 char 단위 state machine).</li>
 *   <li>대소문자는 바꾸지 않는다 — case-sensitive 리터럴/식별자 위험 + 기존 incident 잠금
 *       ("SUM(amount)" vs "sum(amount)" → 불일치) 보존.</li>
 *   <li>정규형은 <b>오직 비교에만</b> 쓴다 — 저장(updateExpression/updateJoin)에는 절대 쓰지
 *       않는다(실행용 SQL 포맷 보존). 멱등: {@code normalize(normalize(x)) == normalize(x)}.</li>
 * </ul>
 *
 * <p>정규형끼리만 비교하므로 "GROUP BY"→"GROUPBY" 같은 토큰 경계 파괴는 양쪽 동일 처리라 무해.
 * 두 distinct expr 의 정규형이 같아지면 = 리터럴 밖 공백만 다른 사실상 중복 → AMBIGUOUS 로 안전 처리.
 */
public final class SqlExprNormalizer {

    private SqlExprNormalizer() {}

    public static String normalize(String expr) {
        if (expr == null || expr.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(expr.length());
        char quote = 0; // 0 = 리터럴 밖, '\'' / '"' = 그 따옴표 리터럴 안
        for (int i = 0; i < expr.length(); i++) {
            char c = expr.charAt(i);
            if (quote != 0) {
                sb.append(c);
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '\'' || c == '"') {
                quote = c;
                sb.append(c);
            } else if (!Character.isWhitespace(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * 후보 목록을 정규형으로 매칭해 입력 expr 과 일치하는 단일 entity 를 해석한다.
     *
     * @param candidates versionId-scoped 전체 후보 (expression 또는 join)
     * @param exprOf     candidate 의 raw expr 추출자 (예: {@code SemanticExpression::getExpr})
     * @param rawInput   LLM 이 넘긴 식별용 expr (raw, 미정규화)
     * @return UNIQUE(entity) / NONE / AMBIGUOUS(충돌 raw expr 목록)
     */
    public static <T> Resolution<T> resolveUnique(List<T> candidates,
                                                  Function<T, String> exprOf,
                                                  String rawInput) {
        String target = normalize(rawInput);
        List<T> matches = new ArrayList<>();
        if (candidates != null) {
            for (T candidate : candidates) {
                if (candidate == null) continue;
                if (target.equals(normalize(exprOf.apply(candidate)))) {
                    matches.add(candidate);
                }
            }
        }
        if (matches.isEmpty()) {
            return Resolution.none();
        }
        if (matches.size() == 1) {
            return Resolution.unique(matches.get(0));
        }
        List<String> colliding = new ArrayList<>(matches.size());
        for (T m : matches) {
            colliding.add(exprOf.apply(m));
        }
        return Resolution.ambiguous(colliding);
    }

    /** {@link #resolveUnique} 결과. */
    public static final class Resolution<T> {

        public enum Kind { UNIQUE, NONE, AMBIGUOUS }

        private final Kind kind;
        private final T entity;
        private final List<String> collidingExprs;

        private Resolution(Kind kind, T entity, List<String> collidingExprs) {
            this.kind = kind;
            this.entity = entity;
            this.collidingExprs = collidingExprs;
        }

        static <T> Resolution<T> unique(T entity) {
            return new Resolution<>(Kind.UNIQUE, entity, List.of());
        }

        static <T> Resolution<T> none() {
            return new Resolution<>(Kind.NONE, null, List.of());
        }

        static <T> Resolution<T> ambiguous(List<String> collidingExprs) {
            return new Resolution<>(Kind.AMBIGUOUS, null, List.copyOf(collidingExprs));
        }

        public Kind kind() {
            return kind;
        }

        public boolean isUnique() {
            return kind == Kind.UNIQUE;
        }

        public boolean isNone() {
            return kind == Kind.NONE;
        }

        public boolean isAmbiguous() {
            return kind == Kind.AMBIGUOUS;
        }

        /** UNIQUE 일 때만 non-null. */
        public T entity() {
            return entity;
        }

        /** AMBIGUOUS 일 때 충돌한 raw expr 목록 (그 외 빈 리스트). */
        public List<String> collidingExprs() {
            return collidingExprs;
        }
    }
}
