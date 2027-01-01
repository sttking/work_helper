package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExprComments;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — expr 안의 {@code /* *}{@code /} 주석만 설명으로 읽히고, 문자열 리터럴·인용 식별자 안의
 *          {@code /*} 는 SQL 그대로 남는다. 주석을 뗀 SQL 은 주석 자리에 공백 하나만 다르다.
 *          invariant — 주석의 경계는 SQL 파서와 같다: 블록 주석은 겹치고, {@code --} 줄 안의 {@code /*} 는
 *          주석을 열지 않는다. 그 경계 밖의 {@code [[..]]} 인용과 닫히지 않은 주석은 찾아 낸다.
 *
 * Rule: SLR-I15
 */
class ExprCommentsTest {

    private static final String CASE_WITH_COMMENTS = """
            /* '일반예금' 질문의 과목 */
            CASE WHEN ACCD LIKE '2011202%' THEN '정기예금' /* 정기예금 */
                 WHEN ACCD = '2040901205' THEN 'RP' /* 환매조건부채권 */ END""";

    @Test
    @DisplayName("주석 본문은 줄마다 이어 나오고, 주석 사이의 SQL 은 들어오지 않는다")
    void extract_returnsCommentBodiesInOrder() {
        assertThat(ExprComments.extract(CASE_WITH_COMMENTS))
                .isEqualTo("'일반예금' 질문의 과목\n정기예금\n환매조건부채권");
    }

    @Test
    @DisplayName("주석을 떼도 SQL 의 글자는 그대로이고 주석 자리는 공백 하나가 된다")
    void strip_removesCommentsOnly() {
        assertThat(ExprComments.strip("a/*x*/b")).isEqualTo("a b");
        assertThat(ExprComments.strip(" /* 머리 */ SUM(x) /* 꼬리 */ ")).isEqualTo("SUM(x)");
        assertThat(ExprComments.strip(CASE_WITH_COMMENTS)).doesNotContain("/*").doesNotContain("*/")
                .contains("'2011202%'").contains("'정기예금'");
    }

    @Test
    @DisplayName("문자열 리터럴·인용 식별자 안의 /* 는 주석이 아니다")
    void commentMarkerInsideQuotes_isNotAComment() {
        String like = "x LIKE '%/*%' AND y = 1 /* 진짜 주석 */";
        assertThat(ExprComments.extract(like)).isEqualTo("진짜 주석");
        assertThat(ExprComments.strip(like)).isEqualTo("x LIKE '%/*%' AND y = 1");

        String escaped = "x = 'it''s /* not */' /* c */";
        assertThat(ExprComments.extract(escaped)).isEqualTo("c");
        assertThat(ExprComments.strip(escaped)).isEqualTo("x = 'it''s /* not */'");

        String identifiers = "\"a/*b\" + [c/*d] + `e/*f` /* g */";
        assertThat(ExprComments.extract(identifiers)).isEqualTo("g");
    }

    @Test
    @DisplayName("닫히지 않은 /* 는 주석이 아니라 원문 그대로 둔다")
    void unterminatedComment_isLeftAlone() {
        assertThat(ExprComments.strip("SUM(x) /* 닫히지 않음")).isEqualTo("SUM(x) /* 닫히지 않음");
        assertThat(ExprComments.extract("SUM(x) /* 닫히지 않음")).isEmpty();
    }

    @Test
    @DisplayName("주석이 없거나 null 이면 값을 건드리지 않고 돌려준다")
    void noComment_isIdentity() {
        assertThat(ExprComments.strip(null)).isNull();
        assertThat(ExprComments.strip(" SUM(x) ")).isEqualTo(" SUM(x) ");
        assertThat(ExprComments.extract(null)).isEmpty();
    }

    @Test
    @DisplayName("주석 본문은 한 글로 읽히고, 주석이 없으면 null 이다")
    void text_isCommentBodiesOrNull() {
        assertThat(ExprComments.text("SUM(x) /* 주석 */")).isEqualTo("주석");
        assertThat(ExprComments.text("/* 가 */ SUM(x) /* 나 */")).isEqualTo("가\n나");
        assertThat(ExprComments.text("SUM(x)")).isNull();
        assertThat(ExprComments.text(null)).isNull();
    }

    @Test
    @DisplayName("맨 앞 주석을 바꾸면 SQL 은 그대로이고, 맨 앞이 주석이 아니면 앞에 붙는다")
    void withHeader_replacesLeadingComment() {
        assertThat(ExprComments.withHeader("/* 옛 설명 */ SUM(x)", "새 설명")).isEqualTo("/* 새 설명 */\nSUM(x)");
        assertThat(ExprComments.withHeader("SUM(x)", "새 설명")).isEqualTo("/* 새 설명 */\nSUM(x)");
        assertThat(ExprComments.withHeader("/* 옛 설명 */ SUM(x) /* 뒤 */", "새 설명"))
                .isEqualTo("/* 새 설명 */\nSUM(x) /* 뒤 */");
        assertThat(ExprComments.withHeader("/* 옛 설명 */ SUM(x)", "")).isEqualTo("SUM(x)");
        assertThat(ExprComments.withHeader("SUM(x)", "a */ b")).isEqualTo("/* a * / b */\nSUM(x)");
    }

    @Test
    @DisplayName("주석 본문만 고쳐 쓰고 SQL 과 리터럴 속 /* 는 그대로 둔다")
    void rewriteComments_touchesCommentBodiesOnly() {
        String expr = "x LIKE '%/*%' /* [[A]] 와 [[B]] */ AND y = 1 /* [[A]] */";

        String rewritten = ExprComments.rewriteComments(expr, body -> body.replace("[[A]]", "[[C]]"));

        assertThat(rewritten).isEqualTo("x LIKE '%/*%' /* [[C]] 와 [[B]] */ AND y = 1 /* [[C]] */");
    }

    @Test
    @DisplayName("비교 키는 인용 괄호만 벗긴 expr 이라, 저작 표면과 agent 표면이 같은 항목을 같은 키로 짚는다")
    void keyOf_ignoresCitationBracketsOnly() {
        String authoring = "/* [[TB_A.ICN]] 이 있는 계약 — [[다른_항목]] */ TB_A.ICN IS NOT NULL";
        String agentSurface = "/* TB_A.ICN 이 있는 계약 — 다른_항목 */ TB_A.ICN IS NOT NULL";

        assertThat(ExprComments.keyOf(authoring)).isEqualTo(agentSurface);
        assertThat(ExprComments.keyOf(agentSurface)).isEqualTo(agentSurface);
        // 주석 밖의 [[ 는 SQL 이다(Postgres 2차원 배열 등) — 건드리지 않는다
        assertThat(ExprComments.keyOf("ARRAY[[1,2],[3,4]] /* [[A]] */")).isEqualTo("ARRAY[[1,2],[3,4]] /* A */");
    }

    @Test
    @DisplayName("한 줄 주석(--)은 문자열 리터럴·인용 식별자·/* */ 밖에 있을 때만 잡힌다")
    void hasLineComment_ignoresQuotedAndBlockCommentedMarkers() {
        assertThat(ExprComments.hasLineComment("SUM(x) -- 합계")).isTrue();
        assertThat(ExprComments.hasLineComment("a --b")).isTrue();
        assertThat(ExprComments.hasLineComment("/* 설명 */ SUM(x)\n-- 꼬리")).isTrue();

        assertThat(ExprComments.hasLineComment("x LIKE '%--%'")).isFalse();
        assertThat(ExprComments.hasLineComment("\"a--b\" + [c--d] + `e--f`")).isFalse();
        assertThat(ExprComments.hasLineComment("SUM(x) /* '--' 는 쓰지 않는다 */")).isFalse();
        assertThat(ExprComments.hasLineComment("a - b")).isFalse();
        assertThat(ExprComments.hasLineComment("/* 바깥 /* 안 */ -- 아직 주석 */ SUM(x)")).isFalse();
        assertThat(ExprComments.hasLineComment(null)).isFalse();
    }

    @Test
    @DisplayName("겹친 블록 주석은 한 덩어리다 — 안쪽 */ 에서 끝나지 않는다")
    void nestedComment_isOneComment() {
        String nested = "/* 바깥 /* 안쪽 */ 남은 설명 */ SUM(x)";
        assertThat(ExprComments.strip(nested)).isEqualTo("SUM(x)");
        assertThat(ExprComments.extract(nested)).isEqualTo("바깥 /* 안쪽 */ 남은 설명");
    }

    @Test
    @DisplayName("-- 줄 안의 /* 는 주석을 열지 않는다")
    void blockMarkerInsideLineComment_isNotAComment() {
        String expr = "-- 단위 원/*천원\nSUM(x)";
        assertThat(ExprComments.extract(expr)).isEmpty();
        assertThat(ExprComments.hasUnclosedComment(expr)).isFalse();
    }

    @Test
    @DisplayName("주석·문자열 밖의 [[..]] 인용만 집어 낸다")
    void citationOutsideComments_findsOnlyBodyCitations() {
        assertThat(ExprComments.citationOutsideComments("SUM(CASE WHEN [[T.KND]] = '01' THEN 1 END)"))
                .isEqualTo("[[T.KND]]");
        assertThat(ExprComments.citationOutsideComments("/* [[T.KND]] 01=급여 */ SUM(T.AMT)")).isNull();
        assertThat(ExprComments.citationOutsideComments("SUM(T.AMT) -- [[T.AMT]] 합계")).isNull();
        assertThat(ExprComments.citationOutsideComments("/* 바깥 /* 안 */ [[T.AMT]] */ SUM(T.AMT)")).isNull();
        assertThat(ExprComments.citationOutsideComments("NM LIKE '%[[%]]%'")).isNull();
        assertThat(ExprComments.citationOutsideComments("ARRAY[[1,2],[3,4]]")).isNull();
    }

    @Test
    @DisplayName("닫히지 않은 블록 주석을 찾는다 — 겹친 것의 바깥이 안 닫힌 것도")
    void hasUnclosedComment_detectsOpenComment() {
        assertThat(ExprComments.hasUnclosedComment("SUM(x) /* 설명")).isTrue();
        assertThat(ExprComments.hasUnclosedComment("/* 단위 원/*천원 */ SUM(x)")).isTrue();
        assertThat(ExprComments.hasUnclosedComment("x LIKE '%/*%'")).isFalse();
        assertThat(ExprComments.hasUnclosedComment("/* 설명 */ SUM(x)")).isFalse();
    }

    @Test
    @DisplayName("머리 주석으로 넣는 글의 /* 는 띄운다 — 뒤 SQL 이 주석에 먹히지 않는다")
    void withHeader_neutralizesOpeningMarker() {
        String expr = ExprComments.withHeader("SUM(x)", "단위 원/*천원");
        assertThat(ExprComments.hasUnclosedComment(expr)).isFalse();
        assertThat(ExprComments.strip(expr)).isEqualTo("SUM(x)");
    }
}
