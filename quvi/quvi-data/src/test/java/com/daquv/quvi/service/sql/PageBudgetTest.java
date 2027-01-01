package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — ExecuteSql 의 page 는 그 순간 대화가 쓸 수 있는 남은 입력을 넘지 않는다. 쓸 수 있는 입력은
 *          (창 − maxTokens) × 0.9 × 1.4자에서 system prompt·도구 정의를 뺀 크기이고(0.9 밖은 여유), page 를
 *          만들 때마다 그때까지의 대화를 다시 뺀다. 남은 입력이 page 예산보다 크면 예산 그대로이고, 작으면 거기까지로 줄며, 줄어든 page 는 예산을 넘는
 *          첫 행도 싣지 않는다. 창을 모르거나 답을 쓸 몫이 창 이상이면 천장 없이 예산만 따른다.
 *          incident(2026-10-07) — 입력창 32,768 모델에 기본 maxTokens 32,768 이면 천장이 48,000자로 돌아가,
 *          10,000행 결과의 첫 page 하나로 입력창을 넘었다.
 */
class PageBudgetTest {

    @Test
    void inputChars_isUsableTokensTimesCharsPerTokenMinusFixedPrompt() {
        assertThat(PresentationConfig.pageInputChars(32_768, 4_096, 3_000, 0.9, 1.4))
                .isEqualTo((int) (28_672 * 0.9 * 1.4) - 3_000);
        assertThat(PresentationConfig.pageInputChars(32_768, 4_096, 100_000, 0.9, 1.4)).isZero();
    }

    @Test
    void inputChars_unknown_whenWindowUnknownOrAnswerShareFillsWindow() {
        assertThat(PresentationConfig.pageInputChars(null, 4_096, 0, 0.9, 1.4)).isNull();
        assertThat(PresentationConfig.pageInputChars(32_768, 32_768, 0, 0.9, 1.4)).isNull();
    }

    @Test
    void page_keepsBudget_whileRemainingInputIsLarger() {
        PresentationConfig cfg = PresentationConfig.EXEC_SQL.withPageInput(30_000);
        PresentationConfig early = cfg.forUsedChars(10_000);
        assertThat(early.getFullViewMaxChars()).isEqualTo(PresentationConfig.DEFAULT_PAGE_CHARS);
        assertThat(early.isPageClampedByInput()).isFalse();
    }

    @Test
    void page_shrinksToRemainingInput_asTheConversationGrows() {
        PresentationConfig cfg = PresentationConfig.EXEC_SQL.withPageInput(30_000);
        PresentationConfig late = cfg.forUsedChars(27_000);
        assertThat(late.getFullViewMaxChars()).isEqualTo(3_000);
        assertThat(late.isPageClampedByInput()).isTrue();
        assertThat(cfg.forUsedChars(40_000).getFullViewMaxChars()).isEqualTo(1);
    }

    @Test
    void page_followsBudgetOnly_whenInputUnknown() {
        assertThat(PresentationConfig.EXEC_SQL.withPageInput(null).forUsedChars(1_000_000).getFullViewMaxChars())
                .isEqualTo(PresentationConfig.DEFAULT_PAGE_CHARS);
    }

    @Test
    void clampedPage_withNoRoomForOneRow_carriesNoRowsAndSaysSo() {
        List<Object[]> data = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            data.add(new Object[] {i, "값-" + i});
        }
        SqlResult rows = new SqlResult(List.of(new ColumnHeader("id", ColumnType.INTEGER),
                new ColumnHeader("v", ColumnType.VARCHAR)), data);
        PresentationConfig full = PresentationConfig.EXEC_SQL.withPageInput(10_000).forUsedChars(9_995);

        Map<String, Object> page = ResultPresentation.renderPageMap(rows, 0, 50, 50, full);

        assertThat((List<?>) page.get("rows")).isEmpty();
        assertThat(page).doesNotContainKey("nextOffset");
        assertThat((String) page.get("notice")).contains("입력이 거의 찼습니다").contains("지금까지 읽은 행으로 답합니다");
    }
}
