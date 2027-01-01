package com.daquv.quvi.service.sql;

import com.daquv.quvi.service.sql.EncWrapper.Result;
import com.daquv.quvi.service.sql.access.AccessShaper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 암호화 컬럼의 조건 방향(값 감싸기)과 출력 방향(복호화 목록)은 별개로 판정되고,
 * 조건 값은 따옴표 안의 {@code {{enc.정책명:값}}} 토큰으로 나가며, 감쌀 수 없거나 감싸도 뜻이 맞지 않는
 * 자리를 만나면 쿼리를 거부한다. SELECT 에서 함수로 감싼 암호화 컬럼은 함수 종류가 아니라 컬럼이 놓인
 * 자리(결과로 나가나·그 자리에서 쓰이고 끝나나·값과 맞춰보나)로 가른다.
 *
 * <p>셋 다 <b>실행해 봐도 안 걸린다</b>: 못 감싸면 평문이 게이트웨이·DB 로 나가고, 잘못 감싸면
 * 평문과 암호문을 비교해 예외 없이 0 건이 된다.
 *
 * Rule: PX-C10, PX-C11, PX-IENC1, PX-IENC2, PX-IENC3, PX-IENC4, SL-I12
 */
@DisplayName("암호화 컬럼 감싸기")
class EncWrapperTest {

    private static Result wrap(String sql, Map<String, Object> manifest) {
        return EncWrapper.wrap(sql, "postgres", manifest);
    }

    /** 모델 하나짜리 manifest — alias 가 물리 테이블명이다. */
    private static Map<String, Object> manifest(String name, String alias,
                                                List<Map<String, Object>> elements) {
        return Map.of("semantic_tables", List.of(Map.of(
                        "name", name,
                        "node_relation", Map.of("alias", alias),
                        "columns", elements)),
                "expressions", List.of());
    }

    /** {@code encKey} 가 null 이면 평문 컬럼. Map.of 는 null 을 못 담아 LinkedHashMap 을 쓴다. */
    private static Map<String, Object> el(String column, String encKey) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("name", column);
        element.put("column", column);
        element.put("enc_key", encKey);
        return element;
    }

    @SafeVarargs
    private static Map<String, Object> account(Map<String, Object>... elements) {
        return manifest("account", "account", List.of(elements));
    }

    @Nested
    @DisplayName("감싸기")
    class Wrapping {

        @Test
        @DisplayName("등호 비교의 값이 따옴표 안 토큰이 된다 — 게이트웨이가 따옴표를 붙이지 않는다")
        void equalityIsWrapped() {
            Result result = wrap("SELECT * FROM account WHERE enc_acct_no = '110-234'",
                    account(el("enc_acct_no", "PA")));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.applied()).isTrue();
            assertThat(result.sql())
                    .isEqualTo("SELECT * FROM account WHERE enc_acct_no = '{{enc.PA:110-234}}'");
        }

        @Test
        @DisplayName("정책명에 점이 들어가도 그대로 싣는다 — '테이블.컬럼' 을 정책명으로 쓰는 배포가 있다")
        void dottedPolicyNameIsCarriedVerbatim() {
            Result result = wrap("SELECT * FROM account WHERE acno = '110-234'",
                    account(el("acno", "account.acno")));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.sql())
                    .isEqualTo("SELECT * FROM account WHERE acno = '{{enc.account.acno:110-234}}'");
        }

        @Test
        @DisplayName("IN 은 항목마다 감싼다")
        void inListIsWrappedPerItem() {
            Result result = wrap("SELECT * FROM account WHERE enc_acct_no IN ('110-234', '110-999')",
                    account(el("enc_acct_no", "PA")));

            assertThat(result.sql()).isEqualTo("SELECT * FROM account WHERE enc_acct_no IN "
                    + "('{{enc.PA:110-234}}', '{{enc.PA:110-999}}')");
        }

        @Test
        @DisplayName("별칭으로 수식해도 실테이블로 환원해 찾는다")
        void aliasIsResolvedToRealTable() {
            Result result = wrap("SELECT * FROM account a WHERE a.enc_acct_no = '110-234'",
                    account(el("enc_acct_no", "PA")));

            assertThat(result.sql())
                    .isEqualTo("SELECT * FROM account a WHERE a.enc_acct_no = '{{enc.PA:110-234}}'");
        }

        @Test
        @DisplayName("평문 컬럼은 건드리지 않는다 — 같은 SQL 안에 섞여 있어도")
        void plainColumnsAreLeftAlone() {
            Result result = wrap(
                    "SELECT * FROM account WHERE enc_acct_no = '110-234' AND cust_nm = '홍길동'",
                    account(el("enc_acct_no", "PA"), el("cust_nm", null)));

            assertThat(result.sql()).isEqualTo("SELECT * FROM account WHERE "
                    + "enc_acct_no = '{{enc.PA:110-234}}' AND cust_nm = '홍길동'");
        }

        @Test
        @DisplayName("암호화 컬럼이 하나도 없으면 원본 그대로 — 파싱조차 하지 않는다")
        void noEncColumnsMeansUntouched() {
            String sql = "SELECT * FROM account WHERE cust_nm = '홍길동'";
            Result result = wrap(sql, account(el("cust_nm", null)));

            assertThat(result.applied()).isFalse();
            assertThat(result.sql()).isEqualTo(sql);
        }

        @Test
        @DisplayName("암호화 컬럼이 등록돼 있어도 그 컬럼을 안 쓰면 원본 그대로")
        void unusedEncColumnMeansUntouched() {
            String sql = "SELECT * FROM account WHERE cust_nm = '홍길동'";
            Result result = wrap(sql, account(el("enc_acct_no", "PA"), el("cust_nm", null)));

            assertThat(result.applied()).isFalse();
            assertThat(result.sql()).isEqualTo(sql);
        }

        @Test
        @DisplayName("감싼 자리 밖은 글자 하나 안 바뀐다 — 대소문자·공백·주석")
        void nothingOutsideTheSiteChanges() {
            Result result = wrap(
                    "SELECT *   FROM ACCOUNT /* note */ WHERE enc_acct_no   =   '110-234'",
                    account(el("enc_acct_no", "PA")));

            assertThat(result.sql())
                    .isEqualTo("SELECT *   FROM ACCOUNT /* note */ WHERE enc_acct_no   =   '{{enc.PA:110-234}}'");
        }
    }

    @Nested
    @DisplayName("거부 — 감쌀 수 없거나 감싸도 뜻이 맞지 않는 자리")
    class FailClosed {

        @Test
        @DisplayName("LIKE 는 거부한다 — 감싸면 문법은 멀쩡한 채 0 건이 나온다")
        void likeIsRejected() {
            Result result = wrap("SELECT * FROM account WHERE enc_acct_no LIKE '110%'",
                    account(el("enc_acct_no", "PA")));

            assertThat(result.isRejected()).isTrue();
            assertThat(result.rejection()).contains("부분 일치");
            assertThat(result.applied()).isFalse();
        }

        @Test
        @DisplayName("소속 테이블을 확정 못 하면 거부한다 — 소스가 둘인 CTE 의 * 는 어느 쪽 컬럼인지 모른다")
        void unresolvedTableIsRejected() {
            Result result = wrap(
                    "WITH x AS (SELECT * FROM account a, branch b) SELECT * FROM x WHERE x.enc_acct_no = '110-234'",
                    account(el("enc_acct_no", "PA")));

            assertThat(result.isRejected()).isTrue();
            assertThat(result.rejection()).contains("enc_acct_no");
        }

        @Test
        @DisplayName("조건 값에 }} 가 들어 있으면 거부한다 — 토큰이 먼저 닫혀 뒤가 SQL 로 샌다")
        void tokenBreakingValueIsRejected() {
            Result result = wrap("SELECT * FROM account WHERE enc_acct_no = '110}}-234'",
                    account(el("enc_acct_no", "PA")));

            assertThat(result.isRejected()).isTrue();
        }

        @Test
        @DisplayName("이미 감싼 SQL 을 다시 감싸려 하면 거부한다 — 토큰 안에 토큰이 생긴다")
        void doubleWrapIsRejected() {
            Result result = wrap("SELECT * FROM account WHERE enc_acct_no = '{{enc.PA:110-234}}'",
                    account(el("enc_acct_no", "PA")));

            assertThat(result.isRejected()).isTrue();
        }

    }

    @Nested
    @DisplayName("거부 — 감싸는 자리 밖에서 쓰인 암호화 컬럼 (I-ENC3)")
    class UsageOutsideWrappableShapes {

        @Test
        @DisplayName("숫자 리터럴 비교는 거부한다 — 감싸는 자리로 안 잡혀 평문이 그대로 나간다")
        void numericLiteralIsRejected() {
            assertThat(wrap("SELECT * FROM account WHERE enc_acct_no = 1102345",
                    account(el("enc_acct_no", "PA"))).isRejected()).isTrue();
        }

        @Test
        @DisplayName("IN 에 문자열 아닌 것이 섞이면 거부한다 — 목록 전체가 대상에서 빠진다")
        void mixedInListIsRejected() {
            assertThat(wrap("SELECT * FROM account WHERE enc_acct_no IN ('110-1', 2)",
                    account(el("enc_acct_no", "PA"))).isRejected()).isTrue();
        }

        @Test
        @DisplayName("범위 비교는 거부한다 — 암호문 순서는 원본 순서와 무관하다")
        void rangeComparisonIsRejected() {
            assertThat(wrap("SELECT * FROM account WHERE enc_acct_no > '110'",
                    account(el("enc_acct_no", "PA"))).isRejected()).isTrue();
        }

        @Test
        @DisplayName("MAX·MIN 은 거부한다 — 암호문의 최댓값은 원본의 최댓값이 아니다")
        void orderSensitiveAggregateIsRejected() {
            assertThat(wrap("SELECT MAX(enc_acct_no) FROM account",
                    account(el("enc_acct_no", "PA"))).isRejected()).isTrue();
        }

        @Test
        @DisplayName("조건 쪽 함수는 열지 않는다 — TRIM(암호문) 은 감싼 값과 맞춰볼 수 없다")
        void functionInConditionIsRejected() {
            assertThat(wrap("SELECT cust_nm FROM account WHERE TRIM(enc_acct_no) = '110-234'",
                    account(el("enc_acct_no", "PA"), el("cust_nm", null))).isRejected()).isTrue();
        }

        @Test
        @DisplayName("IS NULL 은 통과한다 — 값이 없는 것은 암호문이어도 없다")
        void isNullIsAllowed() {
            assertThat(wrap("SELECT cust_nm FROM account WHERE enc_acct_no IS NULL",
                    account(el("enc_acct_no", "PA"), el("cust_nm", null))).isRejected()).isFalse();
        }

        @Test
        @DisplayName("정렬은 거부한다 — 암호문 순서로 줄 세워봐야 뜻이 없다")
        void orderByIsRejected() {
            assertThat(wrap("SELECT enc_acct_no FROM account ORDER BY enc_acct_no",
                    account(el("enc_acct_no", "PA"))).isRejected()).isTrue();
        }

        @Test
        @DisplayName("암호화 컬럼끼리의 조인은 통과한다 — 양쪽 다 암호문이라 그대로 맞는다")
        void encToEncJoinIsAllowed() {
            List<Map<String, Object>> elements = List.of(el("enc_acct_no", "PA"));
            Map<String, Object> manifest = Map.of("semantic_tables", List.of(
                            Map.of("name", "account", "node_relation", Map.of("alias", "account"),
                                    "columns", elements),
                            Map.of("name", "ledger", "node_relation", Map.of("alias", "ledger"),
                                    "columns", elements)),
                    "expressions", List.of());

            Result result = wrap("SELECT * FROM account a JOIN ledger b"
                    + " ON a.enc_acct_no = b.enc_acct_no", manifest);

            assertThat(result.isRejected()).isFalse();
        }

        /** acct 의 enc_no 는 암호화 컬럼, 같은 이름인 memo 의 enc_no 와 p 의 컬럼은 평문이다. */
        private static Map<String, Object> encryptedAndPlainTables() {
            return Map.of("semantic_tables", List.of(
                            Map.of("name", "acct", "node_relation", Map.of("alias", "acct"),
                                    "columns", List.of(el("enc_no", "PA"), el("nm", null))),
                            Map.of("name", "memo", "node_relation", Map.of("alias", "memo"),
                                    "columns", List.of(el("enc_no", null))),
                            Map.of("name", "p", "node_relation", Map.of("alias", "p"),
                                    "columns", List.of(el("plain_no", null), el("nm", null)))),
                    "expressions", List.of());
        }

        @Test
        @DisplayName("자리 번호로 적은 정렬도 그 번호의 SELECT 항목이 암호화 컬럼이면 거부한다 — 암호문 순서로 엉뚱한 상위 행이 나온다")
        void orderByPositionOfEncryptedColumnIsRejected() {
            for (String sql : List.of(
                    "SELECT enc_no FROM acct ORDER BY 1",
                    "SELECT enc_no, nm FROM acct ORDER BY 1 DESC LIMIT 5",
                    "SELECT nm, TRIM(enc_no) AS t FROM acct ORDER BY 1, 2",
                    "SELECT nm, enc_no FROM acct ORDER BY (2)",
                    "SELECT p.nm, (SELECT enc_no FROM acct) AS e FROM p ORDER BY 2",
                    "SELECT nm FROM p UNION ALL SELECT enc_no FROM acct ORDER BY 1",
                    "(SELECT enc_no FROM acct) ORDER BY 1",
                    "SELECT d.n FROM (SELECT enc_no AS n FROM acct) d ORDER BY 1",
                    "SELECT d.nm FROM (SELECT nm, enc_no FROM acct ORDER BY 2 LIMIT 5) d",
                    "WITH c AS (SELECT enc_no AS n FROM acct UNION ALL SELECT enc_no FROM acct) SELECT n FROM c ORDER BY 1",
                    "SELECT * FROM acct ORDER BY 1",
                    "SELECT p.*, a.enc_no FROM p JOIN acct a ON a.nm = p.nm ORDER BY 3")) {
                Result result = wrap(sql, encryptedAndPlainTables());

                assertThat(result.isRejected()).as(sql).isTrue();
                assertThat(result.rejection()).as(sql).contains("ORDER BY ");
            }
        }

        @Test
        @DisplayName("자리 번호가 평문 항목이나 개수를 가리키거나 창 안의 상수면 통과한다")
        void orderByPositionOfPlainItemIsAllowed() {
            for (String sql : List.of(
                    "SELECT enc_no, nm FROM acct ORDER BY 2",
                    "SELECT nm, COUNT(enc_no) AS n FROM acct GROUP BY nm ORDER BY 2 DESC",
                    "SELECT enc_no, nm FROM acct UNION ALL SELECT plain_no, nm FROM p ORDER BY 2",
                    "SELECT enc_no, ROW_NUMBER() OVER (ORDER BY 1) AS rn FROM acct",
                    "SELECT nm, a.* FROM acct a ORDER BY 1",
                    "SELECT * FROM p ORDER BY 1")) {
                assertThat(wrap(sql, encryptedAndPlainTables()).rejection()).as(sql).isNull();
            }
        }

        @Test
        @DisplayName("암호화 컬럼을 평문 컬럼과 맞춰보면 거부한다 — 평문과 암호문의 비교라 오류 없이 0 건이 된다")
        void encToPlainColumnComparisonIsRejected() {
            for (String sql : List.of(
                    "SELECT p.nm FROM p JOIN acct a ON p.plain_no = a.enc_no",
                    "SELECT p.nm FROM p JOIN acct a ON a.enc_no = p.plain_no",
                    "SELECT p.nm FROM p JOIN acct ON plain_no = enc_no",
                    "SELECT p.nm FROM p, acct a WHERE a.enc_no != p.plain_no",
                    "SELECT a.nm FROM acct a JOIN memo m ON a.enc_no = m.enc_no",
                    "SELECT nm FROM acct WHERE enc_no = nm",
                    "SELECT nm FROM p WHERE EXISTS (SELECT 1 FROM acct a WHERE a.enc_no = p.plain_no)",
                    "SELECT CASE WHEN a.enc_no = p.plain_no THEN 'Y' END AS m FROM p JOIN acct a ON a.nm = p.nm",
                    "SELECT p.nm FROM p JOIN (SELECT enc_no AS n FROM acct) d ON d.n = p.plain_no",
                    "SELECT a.nm FROM acct a JOIN (SELECT TRIM(plain_no) AS n FROM p) d ON a.enc_no = d.n",
                    "SELECT p.nm FROM p JOIN (SELECT enc_no AS n FROM acct UNION ALL SELECT enc_no FROM acct) d"
                            + " ON d.n = p.plain_no",
                    "SELECT a.nm FROM acct a JOIN (SELECT enc_no AS n FROM acct UNION ALL SELECT plain_no FROM p) d"
                            + " ON a.enc_no = d.n")) {
                Result result = wrap(sql, encryptedAndPlainTables());

                assertThat(result.isRejected()).as(sql).isTrue();
                assertThat(result.rejection()).as(sql).contains("평문과 암호문을 비교");
            }
        }

        @Test
        @DisplayName("이름을 바꿔 내보낸 암호화 컬럼끼리, 이름만 같은 평문 컬럼끼리의 비교는 통과한다")
        void sameKindColumnComparisonIsAllowed() {
            for (String sql : List.of(
                    "SELECT a.nm FROM acct a JOIN (SELECT enc_no AS n FROM acct) d ON a.enc_no = d.n",
                    "WITH c AS (SELECT enc_no AS n FROM acct) SELECT a.nm FROM acct a JOIN c ON a.enc_no = c.n",
                    "SELECT a.nm FROM acct a WHERE EXISTS (SELECT 1 FROM acct b WHERE b.enc_no = a.enc_no)",
                    "SELECT p.nm FROM p JOIN memo m ON m.enc_no = p.plain_no",
                    "SELECT a.nm FROM acct a JOIN p ON a.nm = p.nm WHERE a.enc_no = '110'")) {
                assertThat(wrap(sql, encryptedAndPlainTables()).rejection()).as(sql).isNull();
            }
        }

        @Test
        @DisplayName("USING 의 이름이 한쪽에서만 암호화 컬럼이면 거부한다 — ON 의 = 와 같은 비교다")
        void usingEncWithPlainColumnIsRejected() {
            for (String sql : List.of(
                    "SELECT a.nm FROM acct a JOIN memo m USING (enc_no)",
                    "SELECT a.nm FROM memo m LEFT JOIN acct a USING (enc_no)",
                    "SELECT a.nm FROM acct a JOIN p USING (nm) JOIN memo m USING (enc_no)",
                    "SELECT a.nm FROM acct a JOIN acct b USING (nm, enc_no) JOIN memo m USING (enc_no)",
                    "SELECT a.nm FROM acct a JOIN other_table o USING (enc_no)",
                    "SELECT p.nm FROM p JOIN (acct a JOIN memo m USING (enc_no)) ON p.nm = a.nm",
                    "SELECT a.nm FROM acct a, p JOIN acct b USING (enc_no)",
                    "SELECT a.nm FROM acct a JOIN (SELECT plain_no AS enc_no FROM p) d USING (enc_no)",
                    "SELECT p.nm FROM p JOIN (SELECT enc_no AS plain_no FROM acct) d USING (plain_no)",
                    "SELECT 1 AS k FROM (SELECT enc_no FROM acct) JOIN (SELECT enc_no FROM memo) USING (enc_no)",
                    "WITH c AS (SELECT enc_no FROM memo) SELECT a.nm FROM acct a JOIN c USING (enc_no)",
                    "SELECT a.nm FROM acct a JOIN (SELECT enc_no FROM acct UNION ALL SELECT enc_no FROM memo) d"
                            + " USING (enc_no)",
                    "SELECT nm FROM p WHERE EXISTS (SELECT 1 FROM acct a JOIN memo m USING (enc_no))")) {
                Result result = wrap(sql, encryptedAndPlainTables());

                assertThat(result.isRejected()).as(sql).isTrue();
                assertThat(result.rejection()).as(sql).contains("USING", "평문과 암호문을 비교");
            }
        }

        @Test
        @DisplayName("USING 의 이름이 양쪽 다 암호화 컬럼이거나 양쪽 다 평문이면 통과한다")
        void usingSameKindColumnIsAllowed() {
            for (String sql : List.of(
                    "SELECT a.nm FROM acct a JOIN acct b USING (enc_no)",
                    "SELECT a.nm FROM acct a JOIN p USING (nm)",
                    "SELECT a.nm FROM acct a JOIN p USING (nm) JOIN acct b USING (enc_no)",
                    "SELECT m.k FROM memo m JOIN memo n USING (enc_no)",
                    "SELECT p.nm FROM p JOIN (acct a JOIN acct b USING (enc_no)) ON p.nm = a.nm",
                    "SELECT 1 AS k FROM (SELECT enc_no FROM acct) JOIN (SELECT enc_no FROM acct) USING (enc_no)",
                    "WITH c AS (SELECT enc_no FROM acct) SELECT a.nm FROM acct a JOIN c USING (enc_no)",
                    "SELECT a.nm FROM acct a JOIN (SELECT enc_no FROM acct UNION ALL SELECT enc_no FROM acct) d"
                            + " USING (enc_no)")) {
                assertThat(wrap(sql, encryptedAndPlainTables()).rejection()).as(sql).isNull();
            }
        }

        @Test
        @DisplayName("NATURAL JOIN 에 암호화 컬럼이 걸리면 거부한다 — 무엇과 맞춰지는지 SQL 에 적혀 있지 않다")
        void naturalJoinWithEncColumnIsRejected() {
            for (String sql : List.of(
                    "SELECT acct.nm FROM acct NATURAL JOIN memo",
                    "SELECT a.nm FROM memo m natural join acct a",
                    "SELECT a.nm FROM acct a NATURAL JOIN other_table o",
                    "SELECT a.nm FROM acct a JOIN p ON a.nm = p.nm NATURAL JOIN memo m",
                    "SELECT p.nm FROM p JOIN (acct a NATURAL JOIN memo m) ON p.nm = a.nm",
                    "SELECT p.nm FROM p NATURAL JOIN (SELECT enc_no AS plain_no FROM acct) d",
                    "SELECT m.k FROM memo m NATURAL JOIN (SELECT * FROM acct) d",
                    "WITH c AS (SELECT enc_no FROM acct) SELECT m.k FROM memo m NATURAL JOIN c",
                    "SELECT nm FROM p WHERE EXISTS (SELECT 1 FROM acct a NATURAL JOIN memo m)")) {
                Result result = wrap(sql, encryptedAndPlainTables());

                assertThat(result.isRejected()).as(sql).isTrue();
                assertThat(result.rejection()).as(sql).contains("NATURAL JOIN", "평문과 암호문을 비교", "ON");
            }
        }

        @Test
        @DisplayName("NATURAL JOIN 의 양쪽이 암호화 컬럼을 내보내지 않으면 통과한다")
        void naturalJoinWithoutEncColumnIsAllowed() {
            for (String sql : List.of(
                    "SELECT p.nm FROM p NATURAL JOIN memo m",
                    "SELECT p.nm FROM p NATURAL JOIN (SELECT nm FROM acct) d",
                    "SELECT p.nm FROM p NATURAL JOIN memo m JOIN acct a ON a.nm = p.nm")) {
                assertThat(wrap(sql, encryptedAndPlainTables()).rejection()).as(sql).isNull();
            }
        }

        @Test
        @DisplayName("DECODE·simple CASE 에서 암호화 컬럼을 평문 컬럼과 맞춰보면 거부한다 — 늘 '다름' 쪽 결과가 나간다")
        void encToPlainColumnInDecodeOrSimpleCaseIsRejected() {
            for (String sql : List.of(
                    "SELECT DECODE(a.enc_no, p.plain_no, 'Y', 'N') AS m FROM acct a JOIN p ON a.nm = p.nm",
                    "SELECT DECODE(p.plain_no, a.enc_no, 'Y', 'N') AS m FROM acct a JOIN p ON a.nm = p.nm",
                    "SELECT DECODE(a.enc_no, NULL, 'E', a.enc_no, 'Y', p.plain_no, 'P') AS m"
                            + " FROM acct a JOIN p ON a.nm = p.nm",
                    "SELECT CASE a.enc_no WHEN p.plain_no THEN 'Y' END AS m FROM acct a JOIN p ON a.nm = p.nm",
                    "SELECT CASE p.plain_no WHEN a.enc_no THEN 'Y' END AS m FROM acct a JOIN p ON a.nm = p.nm",
                    "SELECT CASE a.enc_no WHEN m.enc_no THEN 'Y' END AS m FROM acct a CROSS JOIN memo m",
                    "SELECT COUNT(DECODE(a.enc_no, p.plain_no, 1)) AS c FROM acct a JOIN p ON a.nm = p.nm",
                    "SELECT COUNT(*) AS c FROM acct a JOIN p ON a.nm = p.nm"
                            + " GROUP BY CASE a.enc_no WHEN p.plain_no THEN 'Y' END",
                    "SELECT d.m FROM (SELECT DECODE(a.enc_no, p.plain_no, 'Y', 'N') AS m"
                            + " FROM acct a JOIN p ON a.nm = p.nm) d",
                    "SELECT DECODE(d.n, p.plain_no, 'Y', 'N') AS m FROM p CROSS JOIN (SELECT enc_no AS n FROM acct) d")) {
                Result result = EncWrapper.wrap(sql, "oracle", encryptedAndPlainTables());

                assertThat(result.isRejected()).as(sql).isTrue();
                assertThat(result.rejection()).as(sql).contains("평문과 암호문을 비교");
            }
        }

        @Test
        @DisplayName("DECODE·simple CASE 에서 암호화 컬럼끼리, 평문 컬럼끼리, NULL 과 맞춰보면 통과한다")
        void sameKindColumnInDecodeOrSimpleCaseIsAllowed() {
            for (String sql : List.of(
                    "SELECT DECODE(a.enc_no, d.n, 'Y', 'N') AS m FROM acct a CROSS JOIN (SELECT enc_no AS n FROM acct) d",
                    "SELECT CASE a.enc_no WHEN b.enc_no THEN 'Y' END AS m FROM acct a JOIN acct b ON a.nm = b.nm",
                    "SELECT DECODE(m.enc_no, p.plain_no, 'Y', 'N') AS m FROM memo m CROSS JOIN p",
                    "SELECT DECODE(NULL, a.enc_no, 'E', p.plain_no, 'P') AS m FROM acct a JOIN p ON a.nm = p.nm",
                    "SELECT DECODE(a.enc_no, NULL, p.plain_no, 'N') AS m FROM acct a JOIN p ON a.nm = p.nm")) {
                assertThat(EncWrapper.wrap(sql, "oracle", encryptedAndPlainTables()).rejection()).as(sql).isNull();
            }
        }

        @Test
        @DisplayName("서브쿼리가 내보낸 암호화 컬럼을 바깥의 평문 컬럼·값과 맞춰보면 거부한다")
        void exportedColumnComparedOutsideSubqueryIsRejected() {
            for (String sql : List.of(
                    "SELECT nm FROM p WHERE plain_no IN (SELECT enc_no FROM acct)",
                    "SELECT nm FROM p WHERE plain_no NOT IN (SELECT enc_no FROM acct)",
                    "SELECT nm FROM p WHERE plain_no = (SELECT enc_no FROM acct WHERE nm = 'k')",
                    "SELECT nm FROM p WHERE plain_no = ANY (SELECT enc_no FROM acct)",
                    "SELECT nm FROM p WHERE '110' IN (SELECT enc_no FROM acct)",
                    "SELECT nm FROM p WHERE (SELECT enc_no FROM acct) = '110'",
                    "SELECT nm FROM p WHERE (SELECT enc_no FROM acct) IN ('110', '111')",
                    "SELECT nm FROM p WHERE (SELECT enc_no FROM acct) > '110'",
                    "SELECT nm FROM p WHERE TRIM((SELECT enc_no FROM acct)) = '110'",
                    "SELECT nm FROM p WHERE plain_no IN (SELECT plain_no FROM p UNION SELECT enc_no FROM acct)",
                    "SELECT nm FROM p WHERE plain_no IN (SELECT d.n FROM (SELECT enc_no AS n FROM acct) d)",
                    "SELECT nm FROM p WHERE plain_no IN (SELECT * FROM (SELECT enc_no AS n FROM acct) d)",
                    "SELECT p.nm FROM p JOIN p q ON q.plain_no = (SELECT enc_no FROM acct)",
                    "SELECT CASE WHEN (SELECT enc_no FROM acct) = '110' THEN 'Y' END AS m FROM p",
                    "SELECT CASE (SELECT enc_no FROM acct) WHEN '110' THEN 'Y' END AS m FROM p",
                    "SELECT MAX((SELECT enc_no FROM acct)) AS m FROM p",
                    "SELECT nm FROM p ORDER BY (SELECT enc_no FROM acct)")) {
                Result result = wrap(sql, encryptedAndPlainTables());

                assertThat(result.isRejected()).as(sql).isTrue();
                assertThat(result.rejection()).as(sql).contains("내보내는 서브쿼리");
            }
        }

        @Test
        @DisplayName("내보낸 암호문을 평문과 맞춰보지 않는 서브쿼리는 통과한다")
        void subqueryNotComparedWithPlaintextIsAllowed() {
            for (String sql : List.of(
                    "SELECT nm FROM p WHERE EXISTS (SELECT enc_no FROM acct WHERE acct.nm = p.nm)",
                    "SELECT nm FROM p WHERE nm IN (SELECT nm FROM acct WHERE enc_no = '110')",
                    "SELECT nm FROM p WHERE plain_no IN (SELECT enc_no FROM memo)",
                    "SELECT nm FROM p WHERE plain_no IN (SELECT d.enc_no FROM (SELECT 'x' AS enc_no FROM p) d)",
                    "SELECT nm FROM p WHERE (SELECT enc_no FROM acct) IS NULL",
                    "SELECT nm FROM p WHERE (SELECT enc_no FROM acct WHERE nm = 'a') = (SELECT enc_no FROM acct WHERE nm = 'b')",
                    "SELECT d.enc_no FROM p JOIN (SELECT enc_no, nm FROM acct) d ON d.nm = p.nm",
                    "WITH c AS (SELECT enc_no FROM acct) SELECT enc_no FROM c",
                    "SELECT COUNT((SELECT enc_no FROM acct)) AS n FROM p",
                    "SELECT CASE (SELECT enc_no FROM acct) WHEN NULL THEN 'N' ELSE 'Y' END AS m FROM p",
                    "SELECT COALESCE((SELECT enc_no FROM acct), '-') AS m FROM p")) {
                assertThat(wrap(sql, encryptedAndPlainTables()).rejection()).as(sql).isNull();
            }
        }

        @Test
        @DisplayName("집합 연산의 가지가 다른 이름으로 내보낸 암호화 컬럼을 바깥에서 값·평문과 맞춰보면 거부한다")
        void columnRenamedInsideSetOperationIsRejectedOutside() {
            String renamed = "(SELECT enc_no AS n, nm FROM acct UNION ALL SELECT enc_no, nm FROM acct) d";
            String secondOnly = "(SELECT plain_no AS n, nm FROM p UNION ALL SELECT enc_no, nm FROM acct) d";
            for (String sql : List.of(
                    "SELECT d.nm FROM " + renamed + " WHERE d.n = '110'",
                    "SELECT nm FROM " + renamed + " WHERE n IN ('110', '111')",
                    "SELECT d.nm FROM " + renamed + " WHERE d.n > '110'",
                    "SELECT d.nm FROM " + renamed + " ORDER BY d.n",
                    "SELECT d.n AS a FROM " + renamed + " ORDER BY a",
                    "SELECT MAX(d.n) AS m FROM " + renamed,
                    "SELECT d.nm FROM " + secondOnly + " WHERE d.n = '110'",
                    "SELECT d.nm FROM (SELECT nm AS n, nm FROM p UNION SELECT nm, nm FROM p"
                            + " UNION SELECT enc_no, nm FROM acct) d WHERE d.n = '110'",
                    "SELECT d.nm FROM (SELECT x.n, x.nm FROM " + renamed.replace(") d", ") x") + ") d WHERE d.n = '110'",
                    "WITH c AS (SELECT enc_no AS n FROM acct UNION ALL SELECT enc_no FROM acct)"
                            + " SELECT COUNT(*) AS k FROM c WHERE c.n = '110'",
                    "WITH RECURSIVE c AS (SELECT enc_no AS n FROM acct UNION ALL SELECT c.n FROM c)"
                            + " SELECT COUNT(*) AS k FROM c WHERE c.n = '110'",
                    "SELECT d.nm FROM (SELECT plain_no AS n, nm FROM p UNION ALL SELECT * FROM acct) d WHERE d.n = '110'",
                    "SELECT nm FROM p WHERE plain_no IN (SELECT d.n FROM " + renamed + ")",
                    "SELECT nm FROM p WHERE plain_no IN (SELECT d.n FROM " + secondOnly + ")",
                    "SELECT nm FROM p WHERE plain_no IN (SELECT * FROM (SELECT enc_no AS n FROM acct"
                            + " UNION ALL SELECT enc_no FROM acct) d)",
                    "SELECT nm FROM p WHERE (SELECT enc_no FROM acct) = (SELECT d.n FROM " + secondOnly + ")")) {
                Result result = wrap(sql, encryptedAndPlainTables());

                assertThat(result.isRejected()).as(sql).isTrue();
                assertThat(result.applied()).as(sql).isFalse();
            }
        }

        @Test
        @DisplayName("집합 연산을 지나도 평문 자리의 조건과 암호문끼리의 비교는 통과한다")
        void plainOrCiphertextOnlyUseOutsideSetOperationIsAllowed() {
            String renamed = "(SELECT enc_no AS n, nm FROM acct UNION ALL SELECT enc_no, nm FROM acct) d";
            for (String sql : List.of(
                    "SELECT d.nm FROM " + renamed + " WHERE d.nm = 'k' ORDER BY d.nm",
                    "SELECT d.nm FROM " + renamed + " WHERE d.n IS NULL",
                    "SELECT d.nm FROM " + renamed + " JOIN acct a ON a.enc_no = d.n",
                    "SELECT d.n, COUNT(*) AS k FROM " + renamed + " GROUP BY d.n",
                    "SELECT nm FROM p WHERE (SELECT enc_no FROM acct) = (SELECT d.n FROM " + renamed + ")",
                    "SELECT nm FROM p WHERE (SELECT enc_no FROM acct) = (SELECT * FROM (SELECT enc_no AS n FROM acct"
                            + " UNION ALL SELECT enc_no FROM acct) d)",
                    "SELECT d.nm FROM (SELECT * FROM acct UNION ALL SELECT * FROM acct) d WHERE d.nm = 'k'",
                    "SELECT d.n FROM (SELECT enc_no AS n FROM memo UNION ALL SELECT plain_no FROM p) d WHERE d.n = '110'",
                    "SELECT d.lvl FROM (SELECT enc_no AS n, 1 AS lvl FROM acct UNION ALL SELECT enc_no, 2 FROM acct) d"
                            + " WHERE d.lvl < 2")) {
                assertThat(wrap(sql, encryptedAndPlainTables()).rejection()).as(sql).isNull();
            }
        }

        @Test
        @DisplayName("컬럼 별칭 목록으로 이름이 바뀐 암호화 컬럼도 자리로 되짚어 값을 감싼다")
        void columnRenamedByAliasListIsWrapped() {
            for (String sql : List.of(
                    "WITH c(n) AS (SELECT enc_no FROM acct) SELECT COUNT(*) AS k FROM c WHERE c.n = '110'",
                    "WITH c(n) AS (SELECT enc_no FROM acct) SELECT COUNT(*) AS k FROM c WHERE n = '110'",
                    "SELECT COUNT(*) AS k FROM (SELECT enc_no FROM acct) d(n) WHERE d.n = '110'",
                    "SELECT COUNT(*) AS k FROM (SELECT nm, enc_no AS x FROM acct) d(a, N) WHERE d.n = '110'",
                    "SELECT COUNT(*) AS k FROM (SELECT nm, enc_no AS x FROM acct) d(a) WHERE d.x = '110'",
                    "WITH c AS (SELECT enc_no FROM acct) SELECT COUNT(*) AS k FROM c x(n) WHERE x.n = '110'",
                    "WITH c(a, n) AS (SELECT nm, enc_no FROM acct) SELECT COUNT(*) AS k FROM c x(b) WHERE x.n = '110'",
                    "WITH c(n) AS (SELECT enc_no FROM acct), e(m) AS (SELECT n FROM c)"
                            + " SELECT COUNT(*) AS k FROM e WHERE e.m = '110'")) {
                Result result = wrap(sql, encryptedAndPlainTables());

                assertThat(result.rejection()).as(sql).isNull();
                assertThat(result.sql()).as(sql).matches(".*'\\{\\{enc\\.[^:]+:110}}'.*");
            }
        }

        @Test
        @DisplayName("컬럼 별칭 목록의 자리를 하나로 정할 수 없으면 값과 맞춰보는 자리에서 거부한다")
        void columnRenamedByAliasListWithoutSettledOwnerIsRejected() {
            for (String sql : List.of(
                    "WITH RECURSIVE c(n, lvl) AS (SELECT enc_no, 1 FROM acct UNION ALL SELECT n, lvl + 1 FROM c)"
                            + " SELECT COUNT(*) AS k FROM c WHERE c.n = '110'",
                    "SELECT COUNT(*) AS k FROM (SELECT plain_no FROM p UNION ALL SELECT enc_no FROM acct) d(n)"
                            + " WHERE d.n = '110'",
                    "SELECT COUNT(*) AS k FROM (SELECT * FROM acct) d(n, m) WHERE d.n = '110'",
                    "SELECT COUNT(*) AS k FROM acct a(n, m) WHERE a.n = '110'",
                    "SELECT COUNT(*) AS k FROM (SELECT enc_no FROM acct) d(n) WHERE d.n > '110'",
                    "SELECT nm FROM p WHERE plain_no IN (SELECT d.n FROM (SELECT enc_no FROM acct) d(n))")) {
                Result result = wrap(sql, encryptedAndPlainTables());

                assertThat(result.isRejected()).as(sql).isTrue();
                assertThat(result.applied()).as(sql).isFalse();
            }
        }

        @Test
        @DisplayName("컬럼 별칭 목록을 지나도 평문 자리의 조건은 그대로 통과한다")
        void plainColumnRenamedByAliasListIsLeftAlone() {
            for (String sql : List.of(
                    "WITH c(n, m) AS (SELECT enc_no, nm FROM acct) SELECT COUNT(*) AS k FROM c WHERE c.m = 'k'",
                    "WITH RECURSIVE c(n, lvl) AS (SELECT enc_no, 1 FROM acct UNION ALL SELECT n, lvl + 1 FROM c)"
                            + " SELECT COUNT(*) AS k FROM c WHERE c.lvl < 3",
                    "SELECT COUNT(*) AS k FROM (SELECT * FROM p) d(n, m) WHERE d.n = '110'",
                    "SELECT COUNT(*) AS k FROM (VALUES ('110')) t(n) WHERE t.n = '110'")) {
                Result result = wrap(sql, encryptedAndPlainTables());

                assertThat(result.rejection()).as(sql).isNull();
                assertThat(result.applied()).as(sql).isFalse();
            }
        }

        @Test
        @DisplayName("소스가 둘 이상인 블록에서 한정자 없이 부른 이름을 그중 하나가 암호화 컬럼으로 내보내면 거부한다")
        void unqualifiedRenamedColumnAmongSeveralSourcesIsRejected() {
            String renamed = "(SELECT enc_no AS n FROM acct) d";
            for (String sql : List.of(
                    "SELECT COUNT(*) AS k FROM p, " + renamed + " WHERE n = '110'",
                    "SELECT COUNT(*) AS k FROM " + renamed + " JOIN p ON p.nm = 'k' AND n IN ('110', '111')",
                    "SELECT COUNT(*) AS k FROM p CROSS JOIN LATERAL " + renamed + " WHERE n = '110'",
                    "SELECT COUNT(*) AS k FROM p, LATERAL " + renamed + " WHERE n = '110'",
                    "SELECT COUNT(*) AS k FROM p, (SELECT enc_no FROM acct) d(n) WHERE n = '110'",
                    "WITH c AS (SELECT enc_no AS n FROM acct) SELECT COUNT(*) AS k FROM p, c WHERE n = '110'",
                    "SELECT COUNT(*) AS k FROM (SELECT n FROM p, " + renamed + ") e WHERE e.n = '110'",
                    "SELECT COUNT(*) AS k FROM (SELECT * FROM p, " + renamed + ") e WHERE e.n = '110'",
                    "SELECT COUNT(*) AS k FROM p, " + renamed + " WHERE n > '110'",
                    "SELECT COUNT(*) AS k FROM p, " + renamed + " WHERE n = p.plain_no",
                    "SELECT p.nm FROM p, " + renamed + " ORDER BY n")) {
                Result result = wrap(sql, encryptedAndPlainTables());

                assertThat(result.isRejected()).as(sql).isTrue();
                assertThat(result.applied()).as(sql).isFalse();
            }
        }

        @Test
        @DisplayName("소스가 둘 이상이어도 한정자로 소속이 정해지거나 평문 컬럼인 이름은 거부하지 않는다")
        void settledOrPlainNameAmongSeveralSourcesIsAllowed() {
            String renamed = "(SELECT enc_no AS n, nm AS m FROM acct) d";
            for (String sql : List.of(
                    "SELECT COUNT(*) AS k FROM p, " + renamed + " WHERE d.n = '110'",
                    "SELECT COUNT(*) AS k FROM p CROSS JOIN LATERAL " + renamed + " WHERE d.n = '110'",
                    "SELECT COUNT(*) AS k FROM acct, LATERAL unnest(ARRAY[1]) u WHERE enc_no = '110'")) {
                Result result = wrap(sql, encryptedAndPlainTables());

                assertThat(result.rejection()).as(sql).isNull();
                assertThat(result.sql()).as(sql).matches(".*'\\{\\{enc\\.[^:]+:110}}'.*");
            }
            for (String sql : List.of(
                    "SELECT COUNT(*) AS k FROM p, " + renamed + " WHERE m = 'k' AND plain_no = '110'",
                    "SELECT COUNT(*) AS k FROM p CROSS JOIN LATERAL " + renamed + " WHERE plain_no = '110'",
                    "SELECT COUNT(*) AS k FROM p, " + renamed + " WHERE n IS NULL",
                    "SELECT COUNT(*) AS k FROM " + renamed + " JOIN (SELECT enc_no AS o FROM acct) e ON n = o")) {
                Result result = wrap(sql, encryptedAndPlainTables());

                assertThat(result.rejection()).as(sql).isNull();
                assertThat(result.applied()).as(sql).isFalse();
            }
        }

        @Test
        @DisplayName("IF() 안에서 값과 맞춰보면 거부한다 — 감싸는 자리가 아니라 평문이 그대로 나간다")
        void literalComparisonInsideIfIsRejected() {
            Map<String, Object> manifest = account(el("enc_acct_no", "PA"));

            for (String sql : List.of(
                    "SELECT IF(enc_acct_no = '110-234', 'Y', 'N') AS m FROM account",
                    "SELECT SUM(IF(enc_acct_no = '110-234', 1, 0)) AS n FROM account",
                    "SELECT IF(enc_acct_no IN ('110-1', '110-2'), 'Y', 'N') AS m FROM account")) {
                Result result = EncWrapper.wrap(sql, "mysql", manifest);

                assertThat(result.isRejected()).as(sql).isTrue();
                assertThat(result.rejection()).as(sql).contains("CASE WHEN enc_acct_no = '값'");
            }
        }

        @Test
        @DisplayName("SELECT 항목의 비교식도 거부한다 — 결과 칸이 평문과 암호문의 비교가 된다")
        void literalComparisonAsProjectionIsRejected() {
            assertThat(wrap("SELECT enc_acct_no = '110-234' AS m FROM account",
                    account(el("enc_acct_no", "PA"))).isRejected()).isTrue();
        }

        @Test
        @DisplayName("IF() 안이라도 암호화 컬럼끼리의 비교는 통과한다 — 감쌀 값이 없다")
        void encToEncComparisonInsideIfIsAllowed() {
            Result result = EncWrapper.wrap("SELECT IF(enc_acct_no = enc_prev_no, 'Y', 'N') AS m FROM account",
                    "mysql", account(el("enc_acct_no", "PA"), el("enc_prev_no", "PA")));

            assertThat(result.isRejected()).isFalse();
        }

        @Test
        @DisplayName("GROUP BY 는 통과한다 — 같은 값이면 같은 암호문이라 묶임이 성립한다")
        void groupByIsAllowed() {
            Result result = wrap("SELECT enc_acct_no FROM account GROUP BY enc_acct_no",
                    account(el("enc_acct_no", "PA")));

            assertThat(result.isRejected()).isFalse();
        }
    }

    @Nested
    @DisplayName("복호화 목록 — 출력 방향 (I-ENC1)")
    class DecryptColumns {

        /** {@code dec_key} 만 있고 {@code enc_key} 는 없는 컬럼 — 출력 전용(로그 payload). */
        private static Map<String, Object> outOnly(String column, String decKey) {
            Map<String, Object> element = new LinkedHashMap<>();
            element.put("name", column);
            element.put("column", column);
            element.put("dec_key", decKey);
            return element;
        }

        /** 암호화·복호화 정책명이 같은 컬럼. */
        private static Map<String, Object> both(String column, String key) {
            Map<String, Object> element = el(column, key);
            element.put("dec_key", key);
            return element;
        }

        @Test
        @DisplayName("별칭이 있으면 별칭이 결과 이름이다 — 게이트웨이가 그 이름표로 찾는다")
        void aliasBecomesResultColumn() {
            Result result = wrap("SELECT enc_acct_no AS 계좌번호 FROM account",
                    account(both("enc_acct_no", "PA")));

            assertThat(result.decryptColumns()).containsExactly(
                    new EncWrapper.DecryptColumn(0, "계좌번호", "enc_acct_no", "PA"));
        }

        @Test
        @DisplayName("조건 방향과 별개다 — 조건에만 쓰는 컬럼은 목록에 없다")
        void conditionOnlyColumnIsNotListed() {
            Result result = wrap("SELECT cust_nm FROM account WHERE enc_rrn = '900101'",
                    account(el("enc_rrn", "PA"), el("cust_nm", null)));

            assertThat(result.decryptColumns()).isEmpty();
            assertThat(result.applied()).isTrue();
        }

        @Test
        @DisplayName("조건 방향과 별개다 — 출력만 하는 컬럼은 키 없이도 목록에 든다")
        void outputOnlyColumnIsListed() {
            Result result = wrap("SELECT enc_payload FROM account",
                    account(outOnly("enc_payload", "LOG")));

            assertThat(result.decryptColumns()).containsExactly(
                    new EncWrapper.DecryptColumn(0, "enc_payload", "enc_payload", "LOG"));
        }

        @Test
        @DisplayName("같은 컬럼을 두 번 뽑으면 별칭마다 한 항목")
        void repeatedColumnYieldsOneEntryPerAlias() {
            Result result = wrap("SELECT enc_acct_no AS a, enc_acct_no AS b FROM account",
                    account(both("enc_acct_no", "PA")));

            assertThat(result.decryptColumns()).extracting(EncWrapper.DecryptColumn::resultColumn)
                    .containsExactly("a", "b");
        }

        @Test
        @DisplayName("SELECT * 는 번호 없이 이름으로만 지목한다 — 몇 개로 펴질지 모른다")
        void starIsExpandedWithoutIndex() {
            Result result = wrap("SELECT * FROM account", account(both("enc_acct_no", "PA")));

            assertThat(result.decryptColumns()).containsExactly(
                    new EncWrapper.DecryptColumn(null, "enc_acct_no", "enc_acct_no", "PA"));
        }

        @Test
        @DisplayName("컬럼 별칭 목록으로 바뀐 칸은 바뀐 이름으로 지목하고, 자리를 셀 수 없으면 거부한다")
        void columnRenamedByAliasListIsListedUnderNewName() {
            Map<String, Object> manifest = account(both("enc_acct_no", "PA"), el("cust_nm", null));

            assertThat(wrap("SELECT d.n FROM (SELECT enc_acct_no FROM account) d(n)", manifest).decryptColumns())
                    .containsExactly(new EncWrapper.DecryptColumn(0, "n", "enc_acct_no", "PA"));
            assertThat(wrap("SELECT * FROM (SELECT cust_nm, enc_acct_no FROM account) d(m, n)", manifest)
                    .decryptColumns())
                    .containsExactly(new EncWrapper.DecryptColumn(null, "n", "enc_acct_no", "PA"));
            assertThat(wrap("SELECT d.n FROM (SELECT * FROM account) d(m, n)", manifest).rejection())
                    .contains("'n'", "소속 테이블");
        }

        @Test
        @DisplayName("컬럼 별칭 목록이 셀 수 없는 자리의 이름을 바꾼 소스를 별표로 펼치면 거부한다 — 옛 이름으로 지목하면 암호문이 그대로 나간다")
        void starOverSourceRenamedByAliasListIsRejected() {
            Map<String, Object> manifest = account(both("enc_acct_no", "PA"), el("cust_nm", null));

            for (String sql : List.of(
                    "SELECT * FROM account a(x, y)",
                    "SELECT a.* FROM account a(x, y)",
                    "SELECT * FROM (SELECT * FROM account) d(m, n)",
                    "SELECT * FROM (SELECT a.*, enc_acct_no FROM account a) d(m, n)",
                    "WITH c(m, n) AS (SELECT * FROM account) SELECT * FROM c")) {
                Result result = wrap(sql, manifest);

                assertThat(result.isRejected()).as(sql).isTrue();
                assertThat(result.rejection()).as(sql).contains("enc_acct_no", "컬럼 별칭 목록");
            }
            // 목록이 별표 앞에서 끝나면 별표가 펴는 칸은 원래 이름 그대로다
            assertThat(wrap("SELECT * FROM (SELECT cust_nm, a.* FROM account a) d(m)", manifest).decryptColumns())
                    .containsExactly(new EncWrapper.DecryptColumn(null, "enc_acct_no", "enc_acct_no", "PA"));
        }

        @Test
        @DisplayName("괄호로 묶은 조인에서 파생 테이블 뒤에 이은 테이블의 칸도, 묶음의 별칭으로 부른 칸도 지목한다")
        void columnsOfAParenthesizedJoinHeadedByADerivedTableAreListed() {
            Map<String, Object> manifest = account(both("enc_acct_no", "PA"), el("cust_nm", null));
            var star = new EncWrapper.DecryptColumn(null, "enc_acct_no", "enc_acct_no", "PA");

            assertThat(wrap("SELECT * FROM ((SELECT 1 AS one) d JOIN account a ON 1 = 1)", manifest).decryptColumns())
                    .containsExactly(star);
            String grouped = " FROM ((SELECT enc_acct_no FROM account) d JOIN (SELECT 1 AS one) e ON 1 = 1) AS j";
            assertThat(wrap("SELECT j.*" + grouped, manifest).decryptColumns()).containsExactly(star);
            assertThat(wrap("SELECT j.enc_acct_no" + grouped, manifest).decryptColumns())
                    .containsExactly(new EncWrapper.DecryptColumn(0, "enc_acct_no", "enc_acct_no", "PA"));
        }

        @Test
        @DisplayName("LATERAL 이 내보낸 칸도 * 에서 지목하고, 여러 소스에서 한정자 없이 뽑으면 거부한다")
        void renamedColumnAmongSeveralSourcesIsListedOrRejected() {
            Map<String, Object> manifest = account(both("enc_acct_no", "PA"), el("cust_nm", null));
            String joined = " FROM branch CROSS JOIN LATERAL (SELECT enc_acct_no AS n FROM account) d";

            assertThat(wrap("SELECT *" + joined, manifest).decryptColumns())
                    .containsExactly(new EncWrapper.DecryptColumn(null, "n", "enc_acct_no", "PA"));
            assertThat(wrap("SELECT d.n" + joined, manifest).decryptColumns())
                    .containsExactly(new EncWrapper.DecryptColumn(0, "n", "enc_acct_no", "PA"));
            assertThat(wrap("SELECT n" + joined, manifest).rejection()).contains("'n'", "소속 테이블");
        }

        @Test
        @DisplayName("SELECT * 로 펴진 칸은 DB 가 결과에 붙이는 이름으로 지목한다 — 이름으로만 찾히니 방언대로 접는다")
        void starResultColumnFollowsDialectFolding() {
            Map<String, Object> manifest = account(both("Enc_Acct_No", "PA"));

            assertThat(EncWrapper.wrap("SELECT * FROM account", "oracle", manifest).decryptColumns())
                    .containsExactly(new EncWrapper.DecryptColumn(null, "ENC_ACCT_NO", "Enc_Acct_No", "PA"));
            assertThat(wrap("SELECT * FROM account", manifest).decryptColumns())
                    .containsExactly(new EncWrapper.DecryptColumn(null, "enc_acct_no", "Enc_Acct_No", "PA"));
            assertThat(EncWrapper.wrap("SELECT * FROM account", "mysql", manifest).decryptColumns())
                    .containsExactly(new EncWrapper.DecryptColumn(null, "Enc_Acct_No", "Enc_Acct_No", "PA"));
        }

        @Test
        @DisplayName("별표가 하나라도 섞이면 나머지 자리도 번호를 매기지 않는다 — 뒤 번호가 통째로 어긋난다")
        void mixedStarDropsIndexEverywhere() {
            Result result = wrap("SELECT a.*, a.enc_acct_no AS 계좌 FROM account a",
                    account(both("enc_acct_no", "PA")));

            assertThat(result.decryptColumns()).extracting(EncWrapper.DecryptColumn::index)
                    .containsOnlyNulls();
        }

        @Test
        @DisplayName("명시 SELECT 절은 0-based 자리 번호를 매긴다")
        void explicitProjectionIsNumbered() {
            Result result = wrap("SELECT cust_nm, enc_acct_no FROM account",
                    account(both("enc_acct_no", "PA"), el("cust_nm", null)));

            assertThat(result.decryptColumns()).containsExactly(
                    new EncWrapper.DecryptColumn(1, "enc_acct_no", "enc_acct_no", "PA"));
        }

        /** account 의 enc_acct_no(PA) 와 card 의 enc_card_no(PC) — 두 테이블, 서로 다른 Decryption Key Name. */
        private static Map<String, Object> accountAndCard() {
            return Map.of("semantic_tables", List.of(
                            Map.of("name", "account", "node_relation", Map.of("alias", "account"),
                                    "columns", List.of(both("enc_acct_no", "PA"), el("cust_nm", null))),
                            Map.of("name", "card", "node_relation", Map.of("alias", "card"),
                                    "columns", List.of(both("enc_card_no", "PC"), both("enc_card_alt", "PA"),
                                            el("card_nm", null)))),
                    "expressions", List.of());
        }

        @Test
        @DisplayName("집합 연산의 뒤 가지가 그 칸에 넣는 암호화 컬럼도 싣는다 — 결과 이름은 첫 가지가 정한다")
        void laterSetOperationBranchIsListed() {
            Result result = wrap("SELECT cust_nm FROM account UNION ALL SELECT enc_card_no FROM card",
                    accountAndCard());

            assertThat(result.isRejected()).isFalse();
            assertThat(result.decryptColumns()).containsExactly(
                    new EncWrapper.DecryptColumn(0, "cust_nm", "enc_card_no", "PC"));
        }

        @Test
        @DisplayName("집합 연산의 뒤 가지에서 가공한 암호화 컬럼은 서브쿼리 안이 아니다 — 거부하지 않고 싣는다")
        void transformedColumnInLaterBranchIsListed() {
            Result result = wrap("SELECT cust_nm AS holder, cust_nm FROM account"
                            + " UNION ALL SELECT card_nm, TRIM(enc_card_no) FROM card",
                    accountAndCard());

            assertThat(result.isRejected()).isFalse();
            assertThat(result.decryptColumns()).containsExactly(
                    new EncWrapper.DecryptColumn(1, "cust_nm", "enc_card_no", "PC"));
        }

        @Test
        @DisplayName("집합 연산의 가지들이 한 칸에 같은 Decryption Key Name 을 넣으면 한 항목이다")
        void sameKeyAcrossBranchesIsOneEntry() {
            Result result = wrap("SELECT enc_acct_no AS acct FROM account UNION SELECT enc_card_alt FROM card",
                    accountAndCard());

            assertThat(result.isRejected()).isFalse();
            assertThat(result.decryptColumns()).containsExactly(
                    new EncWrapper.DecryptColumn(0, "acct", "enc_acct_no", "PA"));
        }

        @Test
        @DisplayName("집합 연산의 가지들이 한 칸에 다른 Decryption Key Name 을 넣으면 거부한다 — 칸 하나에 이름 하나다")
        void differentKeysAcrossBranchesAreRejected() {
            Result result = wrap("SELECT enc_acct_no FROM account UNION ALL SELECT enc_card_no FROM card",
                    accountAndCard());

            assertThat(result.isRejected()).isTrue();
            assertThat(result.rejection()).contains("Decryption Key Name", "enc_acct_no", "enc_card_no");
        }

        @Test
        @DisplayName("집합 연산의 뒤 가지가 별표로 암호화 컬럼을 내보내면 거부한다 — 몇 번째 칸인지 짚을 수 없다")
        void starInLaterBranchIsRejected() {
            Result result = wrap("SELECT cust_nm, cust_nm, cust_nm, cust_nm FROM account"
                            + " UNION ALL SELECT * FROM card",
                    accountAndCard());

            assertThat(result.isRejected()).isTrue();
            assertThat(result.rejection()).contains("*");
        }

        @Test
        @DisplayName("출력 전용 컬럼을 조건에 쓰면 거부한다 — 감쌀 키가 없어 0 건이 된다")
        void outputOnlyColumnInConditionIsRejected() {
            Result result = wrap("SELECT cust_nm FROM account WHERE enc_payload = 'x'",
                    account(outOnly("enc_payload", "LOG"), el("cust_nm", null)));

            assertThat(result.isRejected()).isTrue();
            assertThat(result.rejection()).contains("조회 조건으로 쓸 수 없습니다", "Encryption Key Name");
        }

        @Test
        @DisplayName("다른 테이블의 같은 이름이 암호화 컬럼이어도 소속 테이블에서 출력 전용이면 조건에 쓸 수 없다")
        void outputOnlyColumnInConditionIsJudgedByOwningTable() {
            Map<String, Object> manifest = Map.of("semantic_tables", List.of(
                            Map.of("name", "account", "node_relation", Map.of("alias", "account"),
                                    "columns", List.of(el("acct", "PA"))),
                            Map.of("name", "ledger", "node_relation", Map.of("alias", "ledger"),
                                    "columns", List.of(outOnly("acct", "LOG")))),
                    "expressions", List.of());

            for (String sql : List.of(
                    "SELECT * FROM ledger WHERE acct = '110-234'",
                    "SELECT * FROM ledger b WHERE b.acct IN ('110-234', '110-999')",
                    "SELECT * FROM ledger WHERE acct IS NULL",
                    "SELECT * FROM account a JOIN ledger b ON a.acct = b.acct",
                    "SELECT * FROM account a JOIN ledger b USING (acct)",
                    "SELECT * FROM (SELECT acct FROM ledger) d WHERE d.acct = '110-234'")) {
                Result result = wrap(sql, manifest);

                assertThat(result.isRejected()).as(sql).isTrue();
                assertThat(result.rejection()).as(sql).contains("조회 조건으로 쓸 수 없습니다");
            }
            assertThat(wrap("SELECT b.acct FROM account a JOIN ledger b ON a.cust_nm = b.cust_nm"
                    + " WHERE a.acct = '110-234'", manifest).sql())
                    .contains("a.acct = '{{enc.PA:110-234}}'");
        }

        @Test
        @DisplayName("소속 테이블을 확정 못 한 복호화 대상 이름은 거부한다 — 목록에서 빠지면 암호문이 그대로 나간다")
        void unsettledOutputIsRejected() {
            Map<String, Object> manifest = accountAndCard();

            for (String sql : List.of(
                    "SELECT enc_acct_no FROM account a JOIN card k ON a.cust_nm = k.card_nm",
                    "SELECT TRIM(enc_acct_no) AS acct FROM account a JOIN card k ON a.cust_nm = k.card_nm",
                    "SELECT d.enc_acct_no FROM (SELECT enc_acct_no FROM account"
                            + " UNION ALL SELECT enc_card_alt FROM card) d")) {
                Result result = wrap(sql, manifest);

                assertThat(result.isRejected()).as(sql).isTrue();
                assertThat(result.rejection()).as(sql).contains("enc_acct_no", "소속 테이블");
            }
            assertThat(wrap("SELECT d.n FROM (SELECT enc_acct_no AS n FROM account"
                    + " UNION ALL SELECT enc_card_alt FROM card) d", manifest).rejection())
                    .contains("'n'", "소속 테이블");
        }

        @Test
        @DisplayName("집합 연산이 내보낸 복호화 대상 컬럼을 별표로 펼치면 거부한다 — 목록에서 빠지면 암호문이 그대로 나간다")
        void starOverSetOperationIsRejected() {
            Map<String, Object> manifest = accountAndCard();
            String union = "(SELECT enc_acct_no FROM account UNION ALL SELECT enc_card_alt FROM card) d";

            for (String sql : List.of(
                    "SELECT * FROM " + union,
                    "SELECT d.* FROM " + union,
                    "SELECT * FROM (SELECT enc_acct_no FROM account) a, " + union,
                    "SELECT * FROM (SELECT * FROM " + union + ") e",
                    "SELECT * FROM (SELECT d.enc_acct_no AS n FROM " + union + ") e",
                    "SELECT * FROM (SELECT cust_nm FROM account UNION ALL SELECT enc_acct_no FROM account) d",
                    "SELECT * FROM (SELECT * FROM account UNION ALL SELECT * FROM account) d",
                    "WITH c AS (SELECT enc_acct_no FROM account UNION SELECT enc_acct_no FROM account) SELECT * FROM c",
                    "SELECT cust_nm FROM account UNION ALL SELECT * FROM " + union)) {
                Result result = wrap(sql, manifest);

                assertThat(result.isRejected()).as(sql).isTrue();
                assertThat(result.rejection()).as(sql).contains("*", "enc_acct_no", "Decryption Key Name");
            }
        }

        @Test
        @DisplayName("별표 둘을 지나 이름으로 읽은 복호화 대상 컬럼을 별표로 펼치면 거부한다 — 목록에서 빠지면 암호문이 그대로 나간다")
        void starOverNamedReadThroughTwoStarsIsRejected() {
            Map<String, Object> manifest = accountAndCard();
            String joined = "(SELECT a.*, k.* FROM account a JOIN card k ON a.cust_nm = k.card_nm) d";

            for (String sql : List.of(
                    "SELECT * FROM (SELECT d.enc_acct_no FROM " + joined + ") e",
                    "SELECT e.* FROM (SELECT d.enc_acct_no AS n FROM " + joined + ") e",
                    "WITH c AS (SELECT d.enc_acct_no FROM " + joined + ") SELECT * FROM c")) {
                Result result = wrap(sql, manifest);

                assertThat(result.isRejected()).as(sql).isTrue();
                assertThat(result.rejection()).as(sql).contains("*", "enc_acct_no", "Decryption Key Name");
            }
            Result plain = wrap("SELECT * FROM (SELECT d.cust_nm FROM " + joined + ") e", manifest);
            assertThat(plain.isRejected()).isFalse();
            assertThat(plain.decryptColumns()).isEmpty();
        }

        @Test
        @DisplayName("별표가 펼치는 집합 연산에 복호화 대상이 없으면 통과하고, 나란히 놓인 소스의 것은 그대로 싣는다")
        void starOverPlainSetOperationPasses() {
            Map<String, Object> manifest = accountAndCard();
            String union = "(SELECT cust_nm AS nm FROM account UNION ALL SELECT card_nm FROM card) d";

            Result plain = wrap("SELECT * FROM " + union, manifest);
            assertThat(plain.isRejected()).isFalse();
            assertThat(plain.decryptColumns()).isEmpty();
            for (String sql : List.of(
                    "SELECT * FROM account a JOIN " + union + " ON a.cust_nm = d.nm",
                    "SELECT a.* FROM account a JOIN (SELECT enc_card_no AS nm FROM card"
                            + " UNION ALL SELECT enc_card_no FROM card) d ON 1 = 1")) {
                Result result = wrap(sql, manifest);

                assertThat(result.isRejected()).as(sql).isFalse();
                assertThat(result.decryptColumns()).as(sql).containsExactly(
                        new EncWrapper.DecryptColumn(null, "enc_acct_no", "enc_acct_no", "PA"));
            }
        }

        @Test
        @DisplayName("소속이 정해진 자리와 복호화 대상이 아닌 이름은 그대로 통과한다")
        void settledOrPlainOutputPasses() {
            Map<String, Object> manifest = accountAndCard();

            assertThat(wrap("SELECT a.enc_acct_no FROM account a JOIN card k ON a.cust_nm = k.card_nm",
                    manifest).decryptColumns()).containsExactly(
                    new EncWrapper.DecryptColumn(0, "enc_acct_no", "enc_acct_no", "PA"));
            assertThat(wrap("SELECT cust_nm FROM account a JOIN card k ON a.cust_nm = k.card_nm",
                    manifest).isRejected()).isFalse();
            // 파생 테이블이 계산해 내보낸 값 — 이름이 같아도 암호화 컬럼의 값이 아니다
            assertThat(wrap("SELECT d.enc_acct_no FROM (SELECT 'x' AS enc_acct_no FROM card) d",
                    manifest).isRejected()).isFalse();
        }

        @Test
        @DisplayName("평문 컬럼은 담지 않는다 — 담으면 멀쩡한 값이 깨진다")
        void plainColumnsAreNotListed() {
            Result result = wrap("SELECT cust_nm FROM account", account(el("cust_nm", null)));

            assertThat(result.decryptColumns()).isEmpty();
        }

        @Test
        @DisplayName("SELECT * 면 params 에 index 키 자체가 없다 — null 을 실으면 0번으로 읽힌다")
        void starParamsOmitIndexKey() {
            Map<String, Object> params = wrap("SELECT * FROM account",
                    account(both("enc_acct_no", "PA"))).toRequestParams();

            assertThat(params).isEqualTo(Map.of("decrypt", Map.of("columns", List.of(
                    Map.of("resultColumn", "enc_acct_no", "sourceColumn", "enc_acct_no",
                            "decryptKeyName", "PA")))));
        }

        @Test
        @DisplayName("대상이 없으면 params 자체를 만들지 않는다")
        void noTargetsMeansNullParams() {
            assertThat(wrap("SELECT cust_nm FROM account", account(el("cust_nm", null)))
                    .toRequestParams()).isNull();
        }

        @Test
        @DisplayName("params 모양 — decrypt.columns[{index?, resultColumn, sourceColumn, decryptKeyName}]")
        void requestParamsShape() {
            Map<String, Object> params = wrap("SELECT enc_acct_no AS 계좌번호 FROM account",
                    account(both("enc_acct_no", "PA"))).toRequestParams();

            assertThat(params).isEqualTo(Map.of("decrypt", Map.of("columns", List.of(
                    Map.of("index", 0, "resultColumn", "계좌번호", "sourceColumn", "enc_acct_no",
                            "decryptKeyName", "PA")))));
        }

        @Test
        @DisplayName("복호화 정책명은 암호화 정책명을 베끼지 않는다 — 둘이 다른 고객사가 있다")
        void decryptKeyIsItsOwnValue() {
            Map<String, Object> element = el("enc_acct_no", "ENC_ACCT");
            element.put("dec_key", "DEC_ACCT");

            Result result = wrap("SELECT enc_acct_no FROM account WHERE enc_acct_no = '110-234'",
                    account(element));

            assertThat(result.sql()).contains("'{{enc.ENC_ACCT:110-234}}'");
            assertThat(result.decryptColumns()).containsExactly(
                    new EncWrapper.DecryptColumn(0, "enc_acct_no", "enc_acct_no", "DEC_ACCT"));
        }
    }

    /**
     * 2026-10-20: SELECT 의 {@code DECODE(B.ENC_A, B.ENC_B, 'Y', 'N')}·{@code NVL}·{@code TRIM} 이
     * DB 에서는 도는데 quvi-data 가 실행 전에 거부했다 — 함수 인자로 들어간 암호화 컬럼을 종류와 상관없이 막았다.
     */
    @Nested
    @DisplayName("SELECT 의 함수 — 결과로 나가는 자리는 싣고, 비교에만 쓰이는 자리는 뺀다")
    class FunctionsInProjection {

        private static Map<String, Object> both(String column, String key) {
            Map<String, Object> element = el(column, key);
            element.put("dec_key", key);
            return element;
        }

        /** 암호화 컬럼 둘과 평문 하나. */
        private static Map<String, Object> holders() {
            return account(both("enc_a", "account.enc_a"), both("enc_b", "account.enc_b"),
                    el("cust_nm", null));
        }

        private static Result oracle(String sql) {
            return EncWrapper.wrap(sql, "oracle", holders());
        }

        private static EncWrapper.DecryptColumn dec(Integer index, String result, String source, String key) {
            return new EncWrapper.DecryptColumn(index, result, source, key);
        }

        @Test
        @DisplayName("DECODE 로 암호화 컬럼끼리 비교 — 통과하고, 결과는 평문 'Y'/'N' 이라 복호화 목록에 없다")
        void decodeComparingTwoEncColumns() {
            Result result = oracle("SELECT B.cust_nm, DECODE(B.enc_a, B.enc_b, 'Y', 'N') AS same FROM account B");

            assertThat(result.isRejected()).isFalse();
            assertThat(result.decryptColumns()).isEmpty();
        }

        @Test
        @DisplayName("DECODE 의 결과 자리에 든 암호화 컬럼은 싣는다")
        void decodeResultIsListed() {
            Result result = oracle("SELECT DECODE(cust_nm, NULL, enc_a, enc_b) AS holder FROM account");

            assertThat(result.isRejected()).isFalse();
            assertThat(result.decryptColumns()).containsExactly(dec(0, "holder", "enc_a", "account.enc_a"));
        }

        @Test
        @DisplayName("DECODE 로 암호화 컬럼을 문자열과 비교하면 거부한다 — 그 값은 감싸지지 않는다")
        void decodeAgainstLiteralIsRejected() {
            Result result = oracle("SELECT DECODE(enc_a, '홍길동', 'Y', 'N') FROM account");

            assertThat(result.isRejected()).isTrue();
            assertThat(result.rejection()).contains("CASE WHEN enc_a = '값'");
        }

        @Test
        @DisplayName("searched CASE 의 조건은 지금처럼 감싼다")
        void searchedCaseConditionIsStillWrapped() {
            Result result = oracle("SELECT CASE WHEN enc_a = '홍길동' THEN 'Y' ELSE 'N' END AS hit FROM account");

            assertThat(result.isRejected()).isFalse();
            assertThat(result.sql()).contains("enc_a = '{{enc.account.enc_a:홍길동}}'");
            assertThat(result.decryptColumns()).isEmpty();
        }

        @Test
        @DisplayName("NVL·COALESCE·TRIM 으로 가공한 칸을 싣는다 — 별칭이 없으면 원문이 결과 이름이다")
        void nvlAndCoalesceAreListed() {
            Result result = oracle("SELECT NVL(enc_a, enc_b) AS holder, COALESCE(TRIM(B.enc_b), TRIM(B.enc_a))"
                    + " FROM account B");

            assertThat(result.isRejected()).isFalse();
            assertThat(result.decryptColumns()).containsExactly(
                    dec(0, "holder", "enc_a", "account.enc_a"),
                    dec(1, "COALESCE(TRIM(B.enc_b), TRIM(B.enc_a))", "enc_b", "account.enc_b"));
        }

        @Test
        @DisplayName("평문이 섞이는 칸도 뺀다 하지 않고 싣는다 — 빼면 암호문이 화면에 그대로 나간다")
        void mixedPlainTextColumnIsStillListed() {
            Result result = oracle("SELECT NVL(enc_a, '없음') AS holder, SUBSTR(enc_b, 1, 3) AS head FROM account");

            assertThat(result.isRejected()).isFalse();
            assertThat(result.decryptColumns()).containsExactly(
                    dec(0, "holder", "enc_a", "account.enc_a"),
                    dec(1, "head", "enc_b", "account.enc_b"));
        }

        @Test
        @DisplayName("GROUP BY 가공식·COUNT·PARTITION BY 는 통과한다 — 같은 값이면 같은 암호문이다")
        void groupingAndCountingAreAllowed() {
            Result result = oracle("SELECT NVL(enc_a, enc_b) AS holder, COUNT(DISTINCT enc_b) AS n,"
                    + " ROW_NUMBER() OVER (PARTITION BY enc_a ORDER BY cust_nm) AS rn"
                    + " FROM account GROUP BY NVL(enc_a, enc_b), enc_a, cust_nm");

            assertThat(result.isRejected()).isFalse();
            assertThat(result.decryptColumns()).containsExactly(dec(0, "holder", "enc_a", "account.enc_a"));
        }

        @Test
        @DisplayName("창 안의 ORDER BY 는 거부한다 — 암호문 순서로 번호를 매기면 뜻이 없다")
        void windowOrderByIsRejected() {
            assertThat(oracle("SELECT ROW_NUMBER() OVER (ORDER BY enc_a) AS rn FROM account")
                    .isRejected()).isTrue();
        }

        @Test
        @DisplayName("서브쿼리 안에서 가공해 내보내면 거부한다 — 바깥에서 어느 컬럼으로 풀지 되짚을 수 없다")
        void derivedInsideSubqueryIsRejected() {
            Result result = oracle("SELECT d.holder FROM (SELECT NVL(enc_a, enc_b) AS holder FROM account) d");

            assertThat(result.isRejected()).isTrue();
            assertThat(result.rejection()).contains("맨 바깥 SELECT");
        }

        @Test
        @DisplayName("서브쿼리 안이라도 비교에만 쓰는 DECODE 는 통과한다 — 내보내는 값이 평문이다")
        void compareOnlyInsideSubqueryIsAllowed() {
            Result result = oracle("SELECT d.same FROM (SELECT DECODE(enc_a, enc_b, 'Y', 'N') AS same FROM account) d");

            assertThat(result.isRejected()).isFalse();
            assertThat(result.decryptColumns()).isEmpty();
        }

        @Test
        @DisplayName("스칼라 서브쿼리가 그대로 내보낸 암호화 컬럼은 그 칸을 싣는다 — 함수로 감싸도 같다")
        void scalarSubqueryOutputIsListed() {
            Result bare = oracle("SELECT a.cust_nm, (SELECT b.enc_a FROM account b WHERE b.cust_nm = a.cust_nm) AS holder"
                    + " FROM account a");
            assertThat(bare.isRejected()).isFalse();
            assertThat(bare.decryptColumns()).containsExactly(dec(1, "holder", "enc_a", "account.enc_a"));

            Result wrapped = oracle("SELECT NVL((SELECT enc_b FROM account b WHERE b.cust_nm = a.cust_nm), '없음') AS holder"
                    + " FROM account a JOIN account c ON c.cust_nm = a.cust_nm");
            assertThat(wrapped.isRejected()).isFalse();
            assertThat(wrapped.decryptColumns()).containsExactly(dec(0, "holder", "enc_b", "account.enc_b"));
        }

        @Test
        @DisplayName("스칼라 서브쿼리 칸이 칸 이름을 잃거나 바깥에서 되짚을 수 없으면 거부한다")
        void untraceableScalarSubqueryOutputIsRejected() {
            assertThat(oracle("SELECT a.*, (SELECT b.enc_a FROM account b WHERE b.cust_nm = a.cust_nm)"
                    + " FROM account a").rejection()).contains("별칭");
            assertThat(oracle("SELECT d.holder FROM (SELECT (SELECT b.enc_a FROM account b"
                    + " WHERE b.cust_nm = a.cust_nm) AS holder FROM account a) d").rejection())
                    .contains("맨 바깥 SELECT");
            assertThat(oracle("SELECT (SELECT NVL(b.enc_a, '없음') FROM account b WHERE b.cust_nm = a.cust_nm) AS holder"
                    + " FROM account a").rejection()).contains("맨 바깥 SELECT");
        }

        @Test
        @DisplayName("별표가 섞이면 가공식에 별칭이 있어야 한다 — 번호 없이 이름으로만 칸을 찾는다")
        void starNeedsAliasOnDerivedOutput() {
            assertThat(oracle("SELECT a.*, NVL(a.enc_a, a.enc_b) FROM account a").rejection())
                    .contains("별칭");

            Result aliased = oracle("SELECT a.*, NVL(a.enc_a, a.enc_b) AS holder FROM account a");
            assertThat(aliased.isRejected()).isFalse();
            assertThat(aliased.decryptColumns()).contains(dec(null, "holder", "enc_a", "account.enc_a"));
        }
    }

    @Nested
    @DisplayName("적용 보고")
    class AppliedReport {

        @Test
        @DisplayName("감싼 자리를 테이블·컬럼·키·개수로 알린다 — 값은 담지 않는다")
        void appliedSitesAreReported() {
            Result result = wrap("SELECT * FROM account WHERE enc_acct_no IN ('a', 'b', 'c')",
                    account(el("enc_acct_no", "PA")));

            assertThat(result.appliedSites()).hasSize(1);
            EncWrapper.Applied site = result.appliedSites().get(0);
            assertThat(site.table()).isEqualTo("account");
            assertThat(site.column()).isEqualTo("enc_acct_no");
            assertThat(site.encKey()).isEqualTo("PA");
            assertThat(site.values()).isEqualTo(3);
        }

        @Test
        @DisplayName("여러 자리를 감싸면 자리마다 보고한다")
        void everySiteIsReported() {
            List<Map<String, Object>> elements = new ArrayList<>();
            elements.add(el("enc_acct_no", "PA"));
            elements.add(el("enc_rrn", "PA"));
            Result result = wrap(
                    "SELECT * FROM account WHERE enc_acct_no = '110-234' AND enc_rrn = '900101'",
                    manifest("account", "account", elements));

            assertThat(result.appliedSites()).hasSize(2);
            assertThat(result.appliedSites()).extracting(EncWrapper.Applied::column)
                    .containsExactly("enc_acct_no", "enc_rrn");
        }
    }

    /**
     * 테이블 자리가 {@code (SELECT * FROM t WHERE 조건) a} 로 감싸인 뒤에도 소속이 풀려야 한다. 실테이블에서
     * 멈추면 그 테이블의 암호화 컬럼이 <b>예외 없이</b> 복호화 목록에서 빠지고(암호문이 그대로 나감), 조건
     * 감싸기는 소속을 몰라 거부한다 (2026-10-02, release/v3.0: 셰이핑이 감싼 조인에서 Access Rule 없는
     * 테이블의 마지막 컬럼만 복호화됨). 이 라인은 감싸기가 셰이핑보다 앞이지만, 같은 모양은 질의 본문에도
     * 나온다 — 그 모양을 셰이퍼가 실제로 찍는 텍스트로 잠근다.
     */
    @Nested
    @DisplayName("Access Rule 인라인 뷰를 지나도 — 안쪽 실테이블까지 따라간다")
    class ThroughInlineView {

        private static Map<String, Object> both(String column, String key) {
            Map<String, Object> element = el(column, key);
            element.put("dec_key", key);
            return element;
        }

        private static Map<String, Object> model(String name, List<Map<String, Object>> elements,
                                                 List<Map<String, Object>> accessRules) {
            Map<String, Object> model = new LinkedHashMap<>();
            model.put("name", name);
            model.put("node_relation", Map.of("alias", name));
            model.put("columns", elements);
            model.put("access_rules", accessRules);
            return model;
        }

        /** customer 는 Access Rule 이 걸려 있고 card 는 없다. */
        private static Map<String, Object> customerAndCard() {
            return Map.of("semantic_tables", List.of(
                            model("customer", List.of(both("enc_rrn", "KEY_RRN"), both("enc_phone", "KEY_PHONE"),
                                            el("cust_id", null), el("branch_cd", null)),
                                    // placeholder 없는 규칙 — 남은 {{변수}} 는 따옴표가 없어 파싱되지 않는다
                                    List.of(Map.of("type", "where", "enforcement", "mandatory",
                                            "expression", "branch_cd = '01'"))),
                            model("card", List.of(both("enc_card_no", "KEY_CARD"), el("cust_id", null)),
                                    List.of())),
                    "expressions", List.of());
        }

        private static EncWrapper.DecryptColumn dec(Integer index, String result, String source, String key) {
            return new EncWrapper.DecryptColumn(index, result, source, key);
        }

        @Test
        @DisplayName("셰이퍼를 거친 조인 — Access Rule 테이블의 컬럼도 빠짐없이 복호화 목록에 든다")
        void shapedJoinListsEveryColumn() {
            Map<String, Object> manifest = customerAndCard();
            AccessShaper.ShapeResult shaped = AccessShaper.shape(
                    "SELECT c.enc_rrn, c.enc_phone, k.enc_card_no FROM customer c"
                            + " JOIN card k ON c.cust_id = k.cust_id", "postgres", manifest);
            assertThat(shaped.isApplied()).isTrue();
            assertThat(shaped.getShapedSql()).contains("(SELECT * FROM customer WHERE");

            Result result = wrap(shaped.getShapedSql(), manifest);

            assertThat(result.isRejected()).isFalse();
            assertThat(result.decryptColumns()).containsExactly(
                    dec(0, "enc_rrn", "enc_rrn", "KEY_RRN"),
                    dec(1, "enc_phone", "enc_phone", "KEY_PHONE"),
                    dec(2, "enc_card_no", "enc_card_no", "KEY_CARD"));
            assertThat(result.toRequestParams()).isEqualTo(Map.of("decrypt", Map.of("columns", List.of(
                    Map.of("index", 0, "resultColumn", "enc_rrn", "sourceColumn", "enc_rrn",
                            "decryptKeyName", "KEY_RRN"),
                    Map.of("index", 1, "resultColumn", "enc_phone", "sourceColumn", "enc_phone",
                            "decryptKeyName", "KEY_PHONE"),
                    Map.of("index", 2, "resultColumn", "enc_card_no", "sourceColumn", "enc_card_no",
                            "decryptKeyName", "KEY_CARD")))));
        }

        @Test
        @DisplayName("셰이퍼를 거친 단일 테이블 — 한정자 없는 컬럼도 인라인 뷰 안의 실테이블로 풀린다")
        void shapedSingleTableListsEveryColumn() {
            Map<String, Object> manifest = customerAndCard();
            AccessShaper.ShapeResult shaped = AccessShaper.shape(
                    "SELECT cust_id, enc_rrn AS 주민번호, enc_phone FROM customer", "postgres", manifest);
            assertThat(shaped.isApplied()).isTrue();

            Result result = wrap(shaped.getShapedSql(), manifest);

            assertThat(result.decryptColumns()).containsExactly(
                    dec(1, "주민번호", "enc_rrn", "KEY_RRN"),
                    dec(2, "enc_phone", "enc_phone", "KEY_PHONE"));
        }

        @Test
        @DisplayName("셰이퍼를 거친 SELECT * — 인라인 뷰를 펼쳐 실테이블의 복호화 대상을 담는다")
        void shapedStarListsEveryColumn() {
            Map<String, Object> manifest = customerAndCard();
            AccessShaper.ShapeResult shaped = AccessShaper.shape("SELECT * FROM customer", "postgres", manifest);
            assertThat(shaped.isApplied()).isTrue();

            Result result = wrap(shaped.getShapedSql(), manifest);

            assertThat(result.decryptColumns()).containsExactly(
                    dec(null, "enc_rrn", "enc_rrn", "KEY_RRN"),
                    dec(null, "enc_phone", "enc_phone", "KEY_PHONE"));
        }

        @Test
        @DisplayName("셰이퍼를 거친 조건 — 인라인 뷰 바깥의 암호화 컬럼 조건도 감싼다 (거부하지 않는다)")
        void shapedConditionIsWrapped() {
            Map<String, Object> manifest = customerAndCard();
            AccessShaper.ShapeResult shaped = AccessShaper.shape(
                    "SELECT c.cust_id FROM customer c WHERE c.enc_rrn = '900101'", "postgres", manifest);
            assertThat(shaped.isApplied()).isTrue();

            Result result = wrap(shaped.getShapedSql(), manifest);

            assertThat(result.isRejected()).isFalse();
            assertThat(result.applied()).isTrue();
            assertThat(result.sql()).contains("c.enc_rrn = '{{enc.KEY_RRN:900101}}'");
            assertThat(result.appliedSites()).containsExactly(
                    new EncWrapper.Applied("customer", "enc_rrn", "KEY_RRN", 1));
        }

        @Test
        @DisplayName("파생 테이블이 별칭만 붙여 내보낸 컬럼 — 바깥 이름으로 싣고 원본 컬럼의 정책명을 쓴다")
        void renamedInsideDerivedTable() {
            Result result = wrap("SELECT d.acct FROM (SELECT enc_acct_no AS acct FROM account) d",
                    account(both("enc_acct_no", "PA")));

            assertThat(result.decryptColumns()).containsExactly(dec(0, "acct", "enc_acct_no", "PA"));
        }

        @Test
        @DisplayName("파생 테이블이 이름을 바꾼 암호화 컬럼의 조건 — 원본 컬럼의 키로 감싼다")
        void renamedConditionIsWrappedWithSourceKey() {
            Result result = wrap("SELECT d.acct FROM (SELECT enc_acct_no AS acct FROM account) d"
                            + " WHERE d.acct = '110-234'",
                    account(el("enc_acct_no", "PA")));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.sql()).contains("d.acct = '{{enc.PA:110-234}}'");
            assertThat(result.appliedSites()).containsExactly(
                    new EncWrapper.Applied("account", "enc_acct_no", "PA", 1));
        }

        @Test
        @DisplayName("파생 테이블·CTE 가 이름을 바꾼 암호화 컬럼도 감쌀 수 없는 자리에서는 거부한다")
        void renamedColumnOutsideWrappableShapesIsRejected() {
            Map<String, Object> manifest = account(el("enc_acct_no", "PA"), el("cust_nm", null));
            String derived = "SELECT d.acct FROM (SELECT enc_acct_no AS acct, cust_nm FROM account) d";

            assertThat(wrap(derived + " WHERE d.acct > '110'", manifest).isRejected()).isTrue();
            assertThat(wrap(derived + " WHERE d.acct = 1102345", manifest).isRejected()).isTrue();
            assertThat(wrap(derived + " WHERE TRIM(d.acct) = '110-234'", manifest).isRejected()).isTrue();
            assertThat(wrap(derived + " ORDER BY d.acct", manifest).isRejected()).isTrue();
            assertThat(wrap("SELECT MAX(d.acct) FROM (SELECT enc_acct_no AS acct FROM account) d",
                    manifest).isRejected()).isTrue();
            assertThat(wrap("WITH c AS (SELECT enc_acct_no AS acct FROM account)"
                    + " SELECT acct FROM c ORDER BY acct", manifest).isRejected()).isTrue();
            // 같은 모양이라도 평문 컬럼이면 통과한다
            assertThat(wrap("SELECT d.nm FROM (SELECT cust_nm AS nm FROM account) d ORDER BY d.nm",
                    manifest).isRejected()).isFalse();
        }

        @Test
        @DisplayName("SELECT 별칭으로 부른 암호화 컬럼의 정렬도 거부한다 — 개수처럼 암호문 위에서 성립하는 값은 통과")
        void selectAliasInOrderByIsTraced() {
            Map<String, Object> manifest = account(el("enc_acct_no", "PA"), el("cust_nm", null));

            assertThat(wrap("SELECT enc_acct_no AS a FROM account ORDER BY a", manifest).isRejected()).isTrue();
            assertThat(wrap("SELECT TRIM(enc_acct_no) AS a FROM account ORDER BY a", manifest).isRejected())
                    .isTrue();
            assertThat(wrap("SELECT d.acct AS a FROM (SELECT enc_acct_no AS acct FROM account) d ORDER BY a",
                    manifest).isRejected()).isTrue();
            assertThat(wrap("SELECT cust_nm, COUNT(enc_acct_no) AS n FROM account GROUP BY cust_nm ORDER BY n",
                    manifest).isRejected()).isFalse();
            assertThat(wrap("SELECT enc_acct_no, cust_nm AS nm FROM account ORDER BY nm", manifest).isRejected())
                    .isFalse();
        }

        @Test
        @DisplayName("CTE 를 그대로 지나는 컬럼도 따라간다")
        void throughCte() {
            Result result = wrap("WITH t AS (SELECT * FROM account) SELECT enc_acct_no FROM t",
                    account(both("enc_acct_no", "PA")));

            assertThat(result.decryptColumns()).containsExactly(
                    dec(0, "enc_acct_no", "enc_acct_no", "PA"));
        }

        @Test
        @DisplayName("소스가 둘인 파생 테이블의 * — 어느 쪽 컬럼인지 모르면 단정하지 않고 거부한다")
        void ambiguousStarIsNotGuessed() {
            Result result = wrap("SELECT d.enc_acct_no FROM (SELECT * FROM account a, branch b) d",
                    account(both("enc_acct_no", "PA")));

            assertThat(result.isRejected()).isTrue();
            assertThat(result.decryptColumns()).isEmpty();
        }
    }
}
