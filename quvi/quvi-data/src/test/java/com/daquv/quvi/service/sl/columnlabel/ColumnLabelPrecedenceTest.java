package com.daquv.quvi.service.sl.columnlabel;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.ColumnLabel;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.repository.ColumnLabelRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 같은 {@code (컬럼, Universe)} 에 ACTIVE 라벨이 여럿이어도 조회는 터지지 않고
 * 언제나 같은 하나를 돌려준다: 사람 승인 → 최근 갱신 → 큰 id. 그리고 조회는 그 Universe 밖으로
 * 나가지 않는다 — 옛 전역 행도 남의 Universe 행도 답이 되지 않는다.
 *
 * <p>이 상태는 이례가 아니라 이전의 정상 결과다 — domain 으로 갈려 있던 라벨들이 한 Universe 로
 * 합쳐지면 그대로 나란히 남는다(아무것도 지우지 않는다). 그래서 "행이 하나뿐"이라는 가정으로
 * 되돌리면 그 배포에서 조회가 깨진다.
 */
class ColumnLabelPrecedenceTest extends BaseIntegrationTest {

    private static final String COLUMN = "sale_amt";
    private static final Long UNIVERSE_ID = 4242L;
    private static final ColumnLabelService.LabelScope SCOPE =
            new ColumnLabelService.LabelScope(UNIVERSE_ID);

    @Autowired
    private ColumnLabelService columnLabelService;
    @Autowired
    private ColumnLabelRepository columnLabelRepository;

    @Test
    void humanApprovedLabel_winsOverAutoFrozenOne() {
        save("자동라벨", UNIVERSE_ID, ColumnLabel.AUTO_GATE_REVIEWER);
        save("사람라벨", UNIVERSE_ID, "admin");

        Map<String, ColumnLabel> cached = columnLabelService.findCachedLabels(List.of(COLUMN), SCOPE);

        assertThat(cached.get(COLUMN).getLabel()).isEqualTo("사람라벨");
        assertThat(columnLabelRepository.findByLowerColumnNameInAndUniverseIdAndStatus(
                List.of(COLUMN), UNIVERSE_ID, PromptStatus.ACTIVE)).hasSize(2);
    }

    /** 남의 Universe 라벨은 답이 되지 않는다 — 같은 컬럼명이라도 그쪽은 다른 소스의 어휘다. */
    @Test
    void labelsOfAnotherUniverse_areNotVisible() {
        save("남의 Universe 라벨", UNIVERSE_ID + 1, "admin");
        save("Universe 라벨", UNIVERSE_ID, ColumnLabel.AUTO_GATE_REVIEWER);

        Map<String, ColumnLabel> cached = columnLabelService.findCachedLabels(List.of(COLUMN), SCOPE);

        assertThat(cached.get(COLUMN).getLabel()).isEqualTo("Universe 라벨");
    }

    /** 결과 헤더 표기는 DBMS 가 정한다 — 저장된 표기와 대소문자가 달라도 찾고, 키는 정규화돼 있다. */
    @Test
    void headerCaseDoesNotMatter() {
        save("매출액", UNIVERSE_ID, "admin");

        Map<String, ColumnLabel> cached =
                columnLabelService.findCachedLabels(List.of("SALE_AMT"), SCOPE);

        assertThat(cached.get(COLUMN).getLabel()).isEqualTo("매출액");
    }

    /** 그 Universe 에 행이 없으면 빈 결과 — 다른 스코프의 라벨로 대신 채우지 않는다. */
    @Test
    void noLabelInThisUniverse_resolvesToNothing() {
        save("남의 Universe 라벨", UNIVERSE_ID + 1, "admin");

        Map<String, ColumnLabel> cached = columnLabelService.findCachedLabels(List.of(COLUMN), SCOPE);

        assertThat(cached).doesNotContainKey(COLUMN);
    }

    /**
     * Universe 없는 스코프는 만들 수 없다 — 옛 전역 티어가 타입에서 사라졌다. 같은 사실을 DB 는
     * {@code universe_id NOT NULL} 로, 엔티티는 {@code nullable = false} 로 잠근다.
     */
    @Test
    void scopeWithoutUniverse_cannotBeConstructed() {
        assertThatThrownBy(() -> new ColumnLabelService.LabelScope(null))
                .isInstanceOf(BusinessException.class);
    }

    /** 사람 승인이 갈리지 않으면 최근에 갱신된 쪽. */
    @Test
    void amongAutoLabels_theMostRecentlyUpdatedWins() {
        ColumnLabel older = ColumnLabel.builder().columnName(COLUMN).label("옛라벨")
                .displayType("number").status(PromptStatus.ACTIVE)
                .reviewedBy(ColumnLabel.AUTO_GATE_REVIEWER)
                .id(1L).updatedAt(LocalDateTime.of(2026, 1, 1, 0, 0)).build();
        ColumnLabel newer = ColumnLabel.builder().columnName(COLUMN).label("새라벨")
                .displayType("number").status(PromptStatus.ACTIVE)
                .reviewedBy(ColumnLabel.AUTO_GATE_REVIEWER)
                .id(2L).updatedAt(LocalDateTime.of(2026, 8, 1, 0, 0)).build();

        assertThat(List.of(older, newer).stream().max(ColumnLabel.PRECEDENCE))
                .get()
                .extracting(ColumnLabel::getLabel)
                .isEqualTo("새라벨");
    }

    private void save(String label, Long universeId, String reviewedBy) {
        columnLabelRepository.save(ColumnLabel.builder()
                .columnName(COLUMN)
                .label(label)
                .displayType("number")
                .universeId(universeId)
                .status(PromptStatus.ACTIVE)
                .reviewedBy(reviewedBy)
                .build());
    }
}
