package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.dto.eval.TurnOutcome;

import java.util.List;

/**
 * 작성된 SQL 뒤에 "실행 직전 무엇이 바뀌었나" 를 SQL 주석 블록으로 붙인다.
 *
 * <p><b>화면과 quvibot 이 같은 이 함수의 출력을 본다</b> — 두 소비자가 같은 데이터를 각자 렌더하면
 * 형식이 갈리고, 갈리면 "화면에서 본 것" 과 "에이전트가 받은 것" 을 대조할 수 없게 된다.
 *
 * <p>주석이므로 결과 문자열은 <b>여전히 유효한 SQL</b> 이다 — 복사해서 그대로 실행할 수 있다.
 * 원본 SQL 은 이 함수가 건드리지 않으며(파생 산출), 저장은 원문 + 변형 목록으로만 한다.
 */
public final class SqlRewriteAnnotator {

    private SqlRewriteAnnotator() {
    }

    private static final String HEADER = "-- 실행 직전 변형:";

    public static String annotate(String sql, List<ExecutionRewrite> rewrites) {
        if (sql == null || sql.isBlank() || rewrites == null || rewrites.isEmpty()) {
            return sql;
        }
        StringBuilder sb = new StringBuilder(sql);
        if (sb.charAt(sb.length() - 1) != '\n') {
            sb.append('\n');
        }
        sb.append(HEADER);
        for (ExecutionRewrite r : rewrites) {
            if (r == null || r.to() == null || r.to().isBlank()) continue;
            sb.append("\n--   ").append(label(r.kind())).append(' ');
            if (r.from() != null && !r.from().isBlank()) {
                // 치환 — from 은 위 SQL 에 그대로 있다(그 자리를 찾을 수 있다).
                sb.append(oneLine(r.from())).append(" → ").append(oneLine(r.to()));
            } else {
                // 주입 — 위 SQL 에 대응 자리가 없다. diff 관용구대로 + 로 "덧붙었다".
                sb.append("+ ").append(oneLine(r.to()));
            }
            if (r.target() != null && !r.target().isBlank()) {
                sb.append("  (").append(oneLine(r.target())).append(')');
            }
        }
        return sb.toString();
    }

    // 줄 주석이라 값에 줄바꿈이 남으면 둘째 줄부터 주석 밖으로 나가 실행문에 붙는다
    // (여러 줄로 등록된 Access Rule 표현식, expression 본문).
    private static String oneLine(String value) {
        return value.replaceAll("\\R", " ");
    }

    /**
     * 턴별 gold/pred SQL 에 같은 주석을 붙인 <b>사본</b>을 돌려준다 — 화면은 멀티턴 케이스에서
     * {@code turnResults} 를 소스로 쓰므로, 여기를 원문 그대로 통과시키면 같은 변형이 단일턴에서만
     * 보인다. 특히 주입(RLS)은 SQL 안에 앵커가 없어 이 주석 말고는 나타날 자리가 없다.
     *
     * <p>제자리에서 덮지 않는다 — 덮으면 저장물이 주석본이 되어 재조회 때 주석이 이중으로 붙는다.
     */
    public static List<TurnOutcome> annotateTurns(List<TurnOutcome> turns) {
        if (turns == null || turns.isEmpty()) {
            return turns;
        }
        return turns.stream()
                .map(t -> t == null ? null : t.toBuilder()
                        .goldSql(annotate(t.getGoldSql(), t.getGoldRewrites()))
                        .predSql(annotate(t.getPredSql(), t.getPredRewrites()))
                        .build())
                .toList();
    }

    /**
     * 종류 라벨 — 고정폭으로 맞춰 세로로 읽힌다. 이 라벨이 <b>행동 대상</b>을 가른다:
     * code/sl 은 Semantic Layer 에서 고칠 수 있고, access 는 권한 설정이라 고칠 수 없다.
     */
    private static String label(ExecutionRewrite.Kind kind) {
        if (kind == null) return "?   ";
        return switch (kind) {
            case CODE -> "code";
            case DATE -> "date";
            case SL -> "sl  ";
            case ACCESS_RULE -> "access ";
        };
    }
}
