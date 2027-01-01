package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.PrSelectionMatcher;
import com.daquv.quvi.entity.PrSelectedEntry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.util.Utf8Text;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — PR 선택 identity 의 저장 표현이 <b>입력 길이와 무관하게 고정폭</b>이라는 수량적
 *          보증. prose spec 이 표현하지 못하는 "어떤 입력에도 저장 폭이
 *          유한하다" 를 실행 가능한 형태로 잠근다.
 *
 *          함께 잠그는 것:
 *            - 지문이 매칭 의미를 바꾸지 않는다 (원문이 다르면 지문도 다르다 — 공백만 다른 두 항목이
 *              한 토큰으로 뭉치면 하나를 고를 때 둘 다 반영되는 회귀가 난다)
 *            - 라벨이 바이트 예산 안에 들어온다 (문자 기준 절단은 Oracle 배포에서만 조용히 터진다)
 *            - 대조는 지문 완전 일치뿐이다 — 지문 없는 옛 행을 라벨로, 소스 한정 없는 키를 소스 한정 항목에
 *              넓혀 맞추지 않는다 (넓히면 하나를 골랐는데 여럿이 반영된다)
 *
 * Rule: SV-A11, SV-C15, SV-I9
 */
@DisplayName("PR 선택 identity — 고정폭 지문 / 라벨 바이트 예산 / 지문 완전 일치")
class PrSelectionFingerprintTest {

    /** {@code quvi_pr_selected_entry.entry_key} 폭. Oracle 에선 바이트 단위다. */
    private static final int LABEL_MAX_BYTES = 500;

    private static PrSelectedEntry stored(String label, String hash) {
        return PrSelectedEntry.builder().versionId(1L).entryKey(label).entryKeyHash(hash).build();
    }

    /** 실제 사고를 낸 형태 — expression 의 identity 는 SQL 본문 전체다. */
    private static String longExpressionKey(int bodyLength) {
        StringBuilder body = new StringBuilder("SUM(CASE WHEN ");
        while (body.length() < bodyLength) {
            body.append("acct.txn_amt > 0 AND acct.txn_dt BETWEEN '20250101' AND '20251231' OR ");
        }
        return "expression:" + body.substring(0, bodyLength);
    }

    @Test
    @DisplayName("본문 길이와 무관하게 지문은 항상 64자다 — 컬럼 폭 경계가 사라진다")
    void fingerprintIsFixedWidthRegardlessOfInputLength() {
        // Given: 좁은 폭(500)도 확장 폭(4000)도 넘기는 경계값.
        // expr 컬럼이 4000이고 저장 키는 "expression:" 접두사가 붙은 파생값이라 최대 4011자다.
        for (int len : List.of(1, 500, 4000, 4011, 40_000)) {
            String key = longExpressionKey(len);

            // When
            String token = PrSelectionMatcher.tokenOf(key);

            // Then
            assertThat(token).as("length=%d", len).hasSize(64);
            assertThat(token).as("length=%d", len).matches("[0-9a-f]{64}");
        }
    }

    @Test
    @DisplayName("원문이 다르면 지문도 다르다 — 공백만 다른 두 항목이 뭉치지 않는다")
    void fingerprintDoesNotCollapseWhitespaceVariants() {
        // Given: 리터럴 밖 공백만 다른 두 expression. 현재 diff 는 이 둘을 서로 다른 항목으로 본다.
        String a = "expression:SUM(amount)";
        String b = "expression:SUM( amount )";

        // When / Then: 정규화가 끼어들면 이 단언이 깨지고, 하나를 고르면 둘 다 반영되는 회귀가 난다
        assertThat(PrSelectionMatcher.tokenOf(a)).isNotEqualTo(PrSelectionMatcher.tokenOf(b));
    }

    @Test
    @DisplayName("같은 원문은 같은 지문 — open 시점과 merge 시점의 대조가 성립한다")
    void fingerprintIsStableForSameInput() {
        String key = longExpressionKey(1200);
        assertThat(PrSelectionMatcher.tokenOf(key)).isEqualTo(PrSelectionMatcher.tokenOf(key));
    }

    @Test
    @DisplayName("한글 라벨이 바이트 예산 안에서 잘린다 — 문자 기준 절단이면 Oracle에서 넘친다")
    void labelTruncationRespectsByteBudget() {
        // Given: 한글은 UTF-8 3바이트. 문자 수로 500을 자르면 1500바이트가 되어 VARCHAR2(500)를 넘긴다.
        String korean = "expression:" + "정기예적금_입출금_집계_".repeat(200);

        // When
        String label = Utf8Text.truncateToBytes(korean, LABEL_MAX_BYTES);

        // Then
        assertThat(label.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(LABEL_MAX_BYTES);
        // 코드포인트 경계를 깨지 않았다 — 깨졌다면 치환문자가 섞인다
        assertThat(label).doesNotContain("�");
        assertThat(korean).startsWith(label);
    }

    @Test
    @DisplayName("예산 안에 드는 라벨은 그대로 보존된다")
    void labelWithinBudgetIsUnchanged() {
        String key = "table:t_orders";
        assertThat(Utf8Text.truncateToBytes(key, LABEL_MAX_BYTES)).isEqualTo(key);
    }

    @Test
    @DisplayName("지문이 있는 행은 지문으로 대조된다 — 라벨이 잘려 있어도 매칭이 성립")
    void storedWithHash_matchesByFingerprintNotLabel() {
        // Given: 라벨은 잘렸지만 지문은 원문 전체 기준
        String fullKey = longExpressionKey(4011);
        PrSelectionMatcher matcher = PrSelectionMatcher.ofStored(List.of(
                stored(Utf8Text.truncateToBytes(fullKey, LABEL_MAX_BYTES),
                        PrSelectionMatcher.tokenOf(fullKey))));

        // When / Then: 잘린 라벨이 아니라 원문 전체로 매칭된다
        assertThat(matcher.contains(fullKey)).isTrue();
        assertThat(matcher.unmatchedLabels(List.of(fullKey))).isEmpty();
    }

    @Test
    @DisplayName("지문 없는 행(v2.6.0 이전)은 라벨로 대조되지 않는다 — 어느 키와도 맞지 않고 미발견으로 남는다")
    void rowWithoutHash_isNeverMatchedByLabel() {
        // Given: 지문이 없는 옛 행 — entryKey 칸은 이제 라벨이다
        String label = "table:t_orders";
        PrSelectionMatcher matcher = PrSelectionMatcher.ofStored(List.of(stored(label, null)));

        // When / Then: 라벨과 같은 키도 고르지 않고, 빼지도 않아 merge 가 미발견으로 거부된다
        assertThat(matcher.contains(label)).isFalse();
        assertThat(matcher.size()).isEqualTo(1);
        assertThat(matcher.unmatchedLabels(List.of(label))).containsExactly(label);
    }

    @Test
    @DisplayName("소스 한정 없는 선택은 소스 한정 항목을 집지 않는다 — 동명 테이블 둘 중 하나를 골랐는데 둘이 반영되지 않는다")
    void selectionWithoutSourceQualifier_doesNotPickQualifiedItems() {
        // Given: 소스 3·5 에 같은 이름의 테이블. 저장된 선택은 소스 없는 꼴이다
        String sourceless = "table:t_orders";
        PrSelectionMatcher matcher = PrSelectionMatcher.ofStored(
                List.of(stored(sourceless, PrSelectionMatcher.tokenOf(sourceless))));

        // When / Then
        assertThat(matcher.selectedAmong(List.of("table:3:t_orders", "table:5:t_orders"))).isEmpty();
        assertThat(matcher.keysNotSelected(List.of("table:3:t_orders"))).containsExactly("table:3:t_orders");
        assertThat(matcher.unmatchedLabels(List.of("table:3:t_orders", "table:5:t_orders")))
                .containsExactly(sourceless);
    }

    @Test
    @DisplayName("선택에 없는 키는 부분집합 위반으로 보고된다 (라벨은 읽을 수 있게 축약)")
    void keysNotSelected_reportsReadableLabels() {
        // Given
        String proposed = "table:t_a";
        PrSelectionMatcher matcher = PrSelectionMatcher.ofStored(
                List.of(stored(proposed, PrSelectionMatcher.tokenOf(proposed))));

        // When
        List<String> violations = matcher.keysNotSelected(List.of(proposed, longExpressionKey(4011)));

        // Then: 제안 밖의 것만, 그리고 4000자 SQL 이 그대로 실려 나오지 않는다
        assertThat(violations).hasSize(1);
        assertThat(violations.get(0)).hasSizeLessThan(200);
    }
}
