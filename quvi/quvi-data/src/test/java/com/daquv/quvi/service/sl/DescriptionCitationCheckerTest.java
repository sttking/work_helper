package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.service.sl.DescriptionCitationChecker.Finding;
import com.daquv.quvi.service.sl.DescriptionCitationChecker.FindingKind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.daquv.quvi.service.sl.SlTestFixtures.createColumn;
import static com.daquv.quvi.service.sl.SlTestFixtures.createTable;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 설명 검사는 인용 없이 쓴 테이블·컬럼 이름, 이 version 에 없는 대상을 가리키는 인용, 질의
 *          표면에서 내려간 컬럼을 가리키는 인용을 찾는다. 인용 안의 이름은 언급으로 세지 않고, 산문 속 같은 철자의
 *          낱말(대소문자가 다른 것, 더 긴 식별자의 일부)은 이름으로 보지 않는다. 컬럼 설명 속 그 컬럼 자기
 *          이름도 언급으로 세지 않는다 — 같은 글자의 값(그 이름을 그룹 이름으로 쓰는 공통코드)일 수 있어서다.
 *
 * Rule: SL-I32, SL-I33
 */
class DescriptionCitationCheckerTest {

    private final SemanticTable deposit = createTable(1L, "TB_ADW_DPY100M", "TB_ADW_DPY100M");
    private final SemanticTable customer = createTable(2L, "TB_ADW_MIS201S", "TB_ADW_MIS201S");
    private final SemanticColumn depositIcn = createColumn(11L, 1L, "ICN", "ICN");
    private final SemanticColumn depositCsn = createColumn(12L, 1L, "EDPS_CSN", "EDPS_CSN");
    private final SemanticColumn customerCsn = createColumn(21L, 2L, "EDPS_CSN", "EDPS_CSN");
    private final SemanticColumn customerHidden =
            createColumn(22L, 2L, "RNN", ColumnVisibility.EXCLUDED, "string", "RNN");

    private final DescriptionCitationChecker.Catalog catalog = DescriptionCitationChecker.Catalog.of(
            List.of(deposit, customer), List.of(depositIcn, depositCsn, customerCsn, customerHidden));

    @Test
    @DisplayName("인용한 이름은 언급으로 세지 않고, 인용 없이 쓴 테이블·테이블.컬럼·컬럼 이름은 바꿔 쓸 인용과 함께 잡는다")
    void uncitedNames_areReportedWithSuggestions() {
        List<Finding> findings = catalog.check(
                "[[TB_ADW_DPY100M]] 에서 TB_ADW_DPY100M.ICN 으로 세고, TB_ADW_MIS201S 와 EDPS_CSN 으로 잇는다");

        assertThat(findings).containsExactly(
                new Finding(FindingKind.UNCITED, "TB_ADW_DPY100M.ICN", List.of("[[TB_ADW_DPY100M.ICN]]")),
                new Finding(FindingKind.UNCITED, "TB_ADW_MIS201S", List.of("[[TB_ADW_MIS201S]]")),
                new Finding(FindingKind.UNCITED, "EDPS_CSN",
                        List.of("[[TB_ADW_DPY100M.EDPS_CSN]]", "[[TB_ADW_MIS201S.EDPS_CSN]]")));
    }

    @Test
    @DisplayName("컬럼 설명은 자기 이름을 인용 없이 써도 잡지 않고, 다른 테이블·컬럼 이름은 그대로 잡는다")
    void ownColumnName_inItsOwnDescription_isNotReported() {
        String description = "공통코드에서 GROUP_CD = 'EDPS_CSN' 인 행으로 코드명을 붙인다. "
                + "TB_ADW_DPY100M.EDPS_CSN 은 ICN 과 같은 행에 있고 TB_ADW_MIS201S.EDPS_CSN 으로 잇는다";

        assertThat(catalog.check(description, depositCsn.getColumnId())).containsExactly(
                new Finding(FindingKind.UNCITED, "ICN", List.of("[[TB_ADW_DPY100M.ICN]]")),
                new Finding(FindingKind.UNCITED, "TB_ADW_MIS201S.EDPS_CSN", List.of("[[TB_ADW_MIS201S.EDPS_CSN]]")));
        assertThat(catalog.check(description)).extracting(Finding::text)
                .contains("EDPS_CSN", "TB_ADW_DPY100M.EDPS_CSN");
    }

    @Test
    @DisplayName("한글 이름도 조사를 떼고 영문 이름처럼 잡고, 더 긴 낱말의 일부는 이름으로 보지 않는다")
    void koreanNames_areReportedLikeEnglishOnes() {
        SemanticTable sales = createTable(3L, "AI_매출", "AI_매출");
        SemanticColumn amount = createColumn(31L, 3L, "매출액", "매출액");
        SemanticColumn price = createColumn(32L, 3L, "판매가", "판매가");
        DescriptionCitationChecker.Catalog korean = DescriptionCitationChecker.Catalog.of(
                List.of(sales), List.of(amount, price));

        assertThat(korean.check("AI_매출에서 AI_매출.매출액을 더하고 판매가는 따로 본다. 월매출액·매출액합계는 다른 이름"))
                .containsExactly(
                        new Finding(FindingKind.UNCITED, "AI_매출", List.of("[[AI_매출]]")),
                        new Finding(FindingKind.UNCITED, "AI_매출.매출액", List.of("[[AI_매출.매출액]]")),
                        new Finding(FindingKind.UNCITED, "판매가", List.of("[[AI_매출.판매가]]")));
    }

    @Test
    @DisplayName("대소문자가 다르거나 더 긴 식별자의 일부이거나 조사 아닌 한글이 붙은 낱말은 이름이 아니다")
    void lookalikeWords_areNotMentions() {
        assertThat(catalog.check("icn 은 소문자, ICN_OLD·XICN·ICN값·TB_ADW_MIS201S테이블 은 다른 이름, 한글 조사가 붙은 ICN의 앞"))
                .containsExactly(new Finding(FindingKind.UNCITED, "ICN", List.of("[[TB_ADW_DPY100M.ICN]]")));
    }

    @Test
    @DisplayName("없는 대상을 가리키는 인용과 질의 표면에서 내려간 컬럼을 가리키는 인용을 잡는다")
    void brokenAndInactiveCitations() {
        List<Finding> findings = catalog.check(
                "[[TB_ADW_DPY100M.NO_SUCH]]·[[TB_GONE]]·[[tb_adw_mis201s.rnn]]·[[TB_ADW_MIS201S.EDPS_CSN]]");

        assertThat(findings).containsExactly(
                new Finding(FindingKind.BROKEN, "TB_ADW_DPY100M.NO_SUCH", List.of()),
                new Finding(FindingKind.BROKEN, "TB_GONE", List.of()),
                new Finding(FindingKind.INACTIVE, "tb_adw_mis201s.rnn", List.of()));
    }

    @Test
    @DisplayName("테이블은 model 이름으로도 물리 테이블 이름으로도 인용할 수 있다")
    void citationResolvesByLogicalOrPhysicalName() {
        SemanticTable wrapped = createTable(3L, "Deposit", "TB_ADW_DPY100P");
        DescriptionCitationChecker.Catalog c = DescriptionCitationChecker.Catalog.of(List.of(wrapped), List.of());

        assertThat(c.check("[[Deposit]]·[[TB_ADW_DPY100P]]")).isEmpty();
    }

    @Test
    @DisplayName("Expression·Join 의 name 인용은 대소문자까지 같을 때 있는 대상이고, 없는 이름은 깨진 인용이다")
    void itemNameCitations_resolveExactly() {
        DescriptionCitationChecker.Catalog withNames = DescriptionCitationChecker.Catalog.of(
                List.of(deposit, customer), List.of(depositIcn), List.of("일반예금_과목", "ordersJoin"));

        List<Finding> findings = withNames.check("[[일반예금_과목]] 과 [[ordersJoin]] 은 있고 [[ordersjoin]]·[[없는이름]] 은 없다");

        assertThat(findings).containsExactly(
                new Finding(FindingKind.BROKEN, "ordersjoin", List.of()),
                new Finding(FindingKind.BROKEN, "없는이름", List.of()));
    }

    @Test
    @DisplayName("SQL 식별자 모양의 항목 이름을 인용 없이 쓰면 바꿔 쓸 인용과 함께 잡는다")
    void uncitedItemName_isSuggested() {
        DescriptionCitationChecker.Catalog withNames = DescriptionCitationChecker.Catalog.of(
                List.of(deposit), List.of(depositIcn), List.of("general_deposit"));

        List<Finding> findings = withNames.check("general_deposit 과목을 쓴다");

        assertThat(findings).containsExactly(
                new Finding(FindingKind.UNCITED, "general_deposit", List.of("[[general_deposit]]")));
    }
}
