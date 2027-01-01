package com.daquv.quvi.service.decoding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.ListDecodingRulesHandler;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.DecodingRule;
import com.daquv.quvi.entity.DecodingRuleKind;
import com.daquv.quvi.entity.DecodingRuleParam;
import com.daquv.quvi.entity.DecodingSite;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.ColumnProfileRepository;
import com.daquv.quvi.repository.ColumnProfileValueRepository;
import com.daquv.quvi.repository.DecodingRuleParamRepository;
import com.daquv.quvi.repository.DecodingRuleRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.columnprofile.ColumnProfileStore;
import com.daquv.quvi.service.columnprofile.ColumnProfileStore.Measured;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Location;
import com.daquv.quvi.service.columnprofile.MappedSemanticColumns;
import com.daquv.quvi.service.decoding.DecodingRulePayloadSource.Column;
import com.daquv.quvi.service.decoding.DecodingRulePayloadSource.LeaveOut;
import com.daquv.quvi.service.decoding.DecodingRulePayloadSource.Selection;
import com.daquv.quvi.service.sl.BaseSlIntegrationTest;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — VALUE_PENALTY column 규칙은, 그 version 의 활성 semantic column 이 target 을 싣고, 자기 strength 나 켜진
 * {@code *} 규칙의 strength 가 있고, 수집된 Column Profile 이 있고 그것이 complete 일 때만 그 profile 의 값으로 실린다. 하나라도
 * 아니면 그 규칙만 빠진다. 실리는 것은 table 을 뗀 이름(semantic·물리)마다 한 항목이라 규칙은 그 이름의 모든 비교 자리에 걸린다
 * — 그 이름을 쓰는 다른 table 의 활성 column 에도 실릴 규칙이 있어야 하고, 없으면 빠진다(빠짐이 다른 규칙으로 번진다). 이름을
 * 함께 보내는 규칙들은 값을 합치고 가장 약한 strength 로 한 묶음으로 실린다 — 규칙마다 실리는 strength 는 그 규칙이 보내는 이름들의
 * 것 가운데 가장 약한 것이라, 화면이 Mask 로 세는 규칙은 보내는 이름이 모두 Mask 로 실린다. 규칙의 strength 는 자기 것이 {@code *} 의 것을
 * 이기고, 자기 것이 없으면 {@code *} 의 것이다. 재수집이 실패해도 앞선 complete 값은 그대로 실린다. 요청 하나의 값 상한은 묶음의
 * semantic 이름 순으로 걸려, 넘는 묶음과 그 뒤 묶음이 모두 빠진다. 화면과 agent 가 규칙마다 보이는 "실리지 않는다" 는 상한까지
 * 포함해 이 판정과 같다. 한 사람에게 건넬 때는 그 사람이 값을 볼 수 없는 column 도 빠진다. 이름은 그것을 보내는 규칙 하나라도 수치 column 을 겨누면 수치로, 아니면 문자열로 실린다.
 *
 * Rule: DR-I4, DR-I5, DR-A5, DR-C2, DR-C3
 */
@DisplayName("Decoding Rule 이 싣는 column — 활성 semantic column·strength·complete Column Profile")
class DecodingRulePayloadSourceTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String OPERATOR = "operator1";

    @Autowired private SlVersionService versionService;
    @Autowired private DecodingRulePayloadSource payloadSource;
    @Autowired private DecodingRuleService ruleService;
    @Autowired private DecodingRuleRepository ruleRepository;
    @Autowired private DecodingRuleParamRepository paramRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private ColumnProfileStore profileStore;
    @Autowired private MappedSemanticColumns mappedColumns;
    @Autowired private ColumnProfileRepository profileRepository;
    @Autowired private ColumnProfileValueRepository valueRepository;

    private Long universeId;
    private Long sourceId;
    private Long versionId;

    @BeforeEach
    void setUp() {
        universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "initial main");
        versionId = versionService.createBranchForUniverse(universeId,
                "dr-" + UUID.randomUUID().toString().substring(0, 8), "decoding rule", "tester").getVersionId();
        sourceId = universeSourceIdFor(DB_CONN_ID);
        SemanticTable table = tableRepository.save(SemanticTable.builder()
                .versionId(versionId).universeSourceId(sourceId).name("bank").tableName("bank").build());
        column(table, "은행코드", "bank_cd", ColumnVisibility.INCLUDED);
        column(table, "지점코드", "branch_cd", ColumnVisibility.EXCLUDED);
        column(table, "고객등급", "cust_grade", ColumnVisibility.INCLUDED);
        column(table, "상태", "status_cd", ColumnVisibility.INCLUDED);
        column(table, "지역", "region_cd", ColumnVisibility.INCLUDED);
        column(table, "계좌종류", "acct_type", ColumnVisibility.INCLUDED);
    }

    @Test
    @DisplayName("빠지는 사유마다 그 규칙만 빠지고, 나머지는 complete profile 의 값과 이긴 strength 로 실린다")
    void eachColumnRuleIsSentOnlyWhenEveryRowHolds() {
        rule(null, true, Map.of("strength", "3"));
        // #1 EXCLUDED semantic column 만 싣는다 — 이 version 의 질의 표면에 없다
        rule("branch_cd", true, Map.of("strength", "5", "operator", OPERATOR));
        collected("branch_cd", false, "X1");
        // 자기 strength 가 '*' 의 것을 이긴다
        rule("bank_cd", true, Map.of("strength", "7", "operator", OPERATOR));
        collected("bank_cd", false, "B01", "B02");
        // 자기 strength 가 없으면 '*' 의 것. 재수집이 실패해도 앞선 complete 값이 남아 실린다
        rule("cust_grade", true, Map.of("operator", OPERATOR));
        Long grade = collected("cust_grade", false, "VIP", "GOLD");
        profileStore.recordFailure(grade, "timeout");
        // #3 profile 행은 있지만 한 번도 수집되지 않았다
        rule("status_cd", true, Map.of("operator", OPERATOR));
        profileStore.ensure(universeId, location("status_cd"), OPERATOR);
        // #3 profile 이 아예 없다
        rule("acct_type", true, Map.of("operator", OPERATOR));
        // #4 상한에서 끊긴 목록
        rule("region_cd", true, Map.of("operator", OPERATOR));
        collected("region_cd", true, "SEOUL");

        Selection selection = payloadSource.select(versionId);

        assertThat(selection.enabledRules()).isEqualTo(7);
        assertThat(selection.defaultStrength()).isEqualTo(3);
        assertThat(selection.columns()).extracting(Column::name, Column::strength)
                .containsExactly(
                        tuple("cust_grade", 3), tuple("고객등급", 3),
                        tuple("bank_cd", 7), tuple("은행코드", 7));
        assertThat(selection.columns().get(0).values()).containsExactlyInAnyOrder("VIP", "GOLD");
        assertThat(selection.columns().get(2).values()).containsExactlyInAnyOrder("B01", "B02");
        // 화면이 읽는 빠지는 규칙은 요청을 조립할 때의 것과 같다
        assertThat(payloadSource.withoutValues(versionId).leftOut()).isEqualTo(selection.leftOut()).hasSize(4);
    }

    @Test
    @DisplayName("#5 다른 table 의 같은 이름 활성 column 에 실릴 규칙이 없으면 빠진다 — 비활성 column 은 막지 않는다")
    void aColumnRuleWhoseNameAnotherTableUsesWithoutARuleIsLeftOut() {
        SemanticTable account = account();
        // 물리 이름이 bank.status_cd 와 같다
        column(account, "계좌상태", "status_cd", ColumnVisibility.INCLUDED);
        // semantic 이름이 bank.region_cd 의 물리 이름과 같다
        column(account, "region_cd", "acct_region", ColumnVisibility.INCLUDED);
        // 질의 표면에 없는 column 은 비교 자리가 되지 않는다
        column(account, "은행코드", "bank_cd", ColumnVisibility.EXCLUDED);
        rule(null, true, Map.of("strength", "3"));
        rule("status_cd", true, Map.of("operator", OPERATOR));
        collected("status_cd", false, "A");
        rule("region_cd", true, Map.of("operator", OPERATOR));
        collected("region_cd", false, "SEOUL");
        rule("bank_cd", true, Map.of("operator", OPERATOR));
        collected("bank_cd", false, "B01");

        Selection selection = payloadSource.select(versionId);

        assertThat(selection.columns()).extracting(Column::name).containsExactly("bank_cd", "은행코드");
        assertThat(selection.leftOut().values()).containsExactly(LeaveOut.NAME_UNCOVERED, LeaveOut.NAME_UNCOVERED);
    }

    @Test
    @DisplayName("#5 같은 이름 column 마다 규칙이 있으면 한 묶음으로 실린다 — 값은 합치고 strength 는 가장 약한 것")
    void rulesOnSameNamedColumnsAreSentTogetherWithTheUnionOfTheirValues() {
        SemanticTable sales = tableRepository.save(SemanticTable.builder()
                .versionId(versionId).universeSourceId(sourceId).name("sales").tableName("sales").build());
        // 같은 이름에 다른 코드 체계 — bank 쪽은 1·2, sales 쪽은 00001·00002
        column(sales, "판매상태", "status_cd", ColumnVisibility.INCLUDED);
        rule(null, true, Map.of("strength", "3"));
        Long bank = rule("status_cd", true, Map.of("strength", "10", "operator", OPERATOR));
        collected("status_cd", false, "1", "2");
        Long sale = rule("sales", "status_cd", true, Map.of("strength", "6", "operator", OPERATOR));
        collected("sales", "status_cd", false, "00001", "00002", "1");

        Selection selection = payloadSource.select(versionId);

        assertThat(selection.leftOut()).isEmpty();
        assertThat(selection.columns()).extracting(Column::name, Column::strength)
                .containsExactly(tuple("status_cd", 6), tuple("상태", 10), tuple("판매상태", 6));
        // bank 규칙은 '상태' 를 10 으로 보내도 'status_cd' 를 6 으로 보내므로 Mask 가 아니다
        assertThat(selection.sentStrength()).isEqualTo(Map.of(bank, 6, sale, 6));
        assertThat(selection.columns().get(0).values()).containsExactlyInAnyOrder("1", "2", "00001", "00002");
        assertThat(selection.columns().get(1).values()).containsExactlyInAnyOrder("1", "2");
        assertThat(selection.columns().get(2).values()).containsExactlyInAnyOrder("00001", "00002", "1");
    }

    @Test
    @DisplayName("같은 이름 묶음의 규칙은 가장 약한 strength 로 실린다 — 10 과 3 이면 둘 다 3, 10 과 10 이면 둘 다 10. 화면이 읽는 것도 같다")
    void eachRuleOfAGroupIsSentAtTheGroupsLowestStrength() {
        SemanticTable sales = tableRepository.save(SemanticTable.builder()
                .versionId(versionId).universeSourceId(sourceId).name("sales").tableName("sales").build());
        column(sales, "상태", "status_cd", ColumnVisibility.INCLUDED);
        Long bank = rule("status_cd", true, Map.of("strength", "10", "operator", OPERATOR));
        collected("status_cd", false, "1", "2");
        Long sale = rule("sales", "status_cd", true, Map.of("strength", "3", "operator", OPERATOR));
        collected("sales", "status_cd", false, "00001");

        Selection selection = payloadSource.select(versionId);
        Selection onScreen = payloadSource.withoutValues(versionId);

        assertThat(selection.sentStrength()).isEqualTo(Map.of(bank, 3, sale, 3));
        assertThat(onScreen.sentStrength()).isEqualTo(selection.sentStrength());
        assertThat(onScreen.columns()).allSatisfy(c -> assertThat(c.values()).isEmpty());
        // 정한 10 과 다르게 실리는 것만 따로 말한다
        assertThat(onScreen.sentStrengthIfDifferent(bank, Map.of("strength", "10"))).isEqualTo(3);
        assertThat(onScreen.sentStrengthIfDifferent(sale, Map.of("strength", "3"))).isNull();
    }

    @Test
    @DisplayName("같은 이름 묶음의 규칙이 모두 10 이면 둘 다 10 으로 실린다")
    void aGroupWhoseRulesAreAllMaskIsSentMasked() {
        SemanticTable sales = tableRepository.save(SemanticTable.builder()
                .versionId(versionId).universeSourceId(sourceId).name("sales").tableName("sales").build());
        column(sales, "상태", "status_cd", ColumnVisibility.INCLUDED);
        Long bank = rule("status_cd", true, Map.of("strength", "10", "operator", OPERATOR));
        collected("status_cd", false, "1", "2");
        Long sale = rule("sales", "status_cd", true, Map.of("strength", "10", "operator", OPERATOR));
        collected("sales", "status_cd", false, "00001");

        Selection onScreen = payloadSource.withoutValues(versionId);

        assertThat(onScreen.sentStrength()).isEqualTo(Map.of(bank, 10, sale, 10));
        assertThat(onScreen.sentStrengthIfDifferent(bank, Map.of("strength", "10"))).isNull();
    }

    @Test
    @DisplayName("#5 같은 이름 column 의 규칙이 빠지면 그 이름을 보내는 규칙도 빠진다 — 이름을 따라 번진다")
    void aRuleLeftOutLeavesOutTheRulesThatShareItsNames() {
        SemanticTable account = account();
        // account.status_cd 는 물리 이름으로 bank.status_cd 와, semantic 이름으로 bank.region_cd 와 이어진다
        column(account, "region_cd", "status_cd", ColumnVisibility.INCLUDED);
        rule(null, true, Map.of("strength", "3"));
        rule("status_cd", true, Map.of("operator", OPERATOR));
        collected("status_cd", false, "A");
        // bank.region_cd 에는 규칙이 없어 account 규칙이 먼저 빠지고, 그러면 bank.status_cd 의 이름도 덮이지 않는다
        rule("account", "status_cd", true, Map.of("operator", OPERATOR));
        collected("account", "status_cd", false, "Z");
        rule("bank_cd", true, Map.of("operator", OPERATOR));
        collected("bank_cd", false, "B01");

        Selection selection = payloadSource.select(versionId);

        assertThat(selection.columns()).extracting(Column::name).containsExactly("bank_cd", "은행코드");
        assertThat(selection.leftOut().values()).containsExactly(LeaveOut.NAME_UNCOVERED, LeaveOut.NAME_UNCOVERED);
        assertThat(payloadSource.withoutValues(versionId).leftOut()).isEqualTo(selection.leftOut());
    }

    @Test
    @DisplayName("수치 column 을 보내는 이름은 수치로 실린다 — 같은 이름 묶음에 문자열 column 이 섞여도, 문자열 column 만 보내는 이름은 문자열")
    void aNameSentForANumericColumnTravelsAsANumber() {
        SemanticTable sales = tableRepository.save(SemanticTable.builder()
                .versionId(versionId).universeSourceId(sourceId).name("sales").tableName("sales").build());
        // 물리 이름 status_cd 를 bank(varchar)와 sales(수치)가 같이 쓴다
        column(sales, "판매상태", "status_cd", "NUMBER(5)", ColumnVisibility.INCLUDED);
        SemanticTable branch = tableRepository.save(SemanticTable.builder()
                .versionId(versionId).universeSourceId(sourceId).name("branch").tableName("branch").build());
        column(branch, "지점번호", "branch_no", "integer", ColumnVisibility.INCLUDED);
        rule(null, true, Map.of("strength", "3"));
        rule("cust_grade", true, Map.of("operator", OPERATOR));
        collected("cust_grade", false, "VIP");
        rule("status_cd", true, Map.of("operator", OPERATOR));
        collected("status_cd", false, "A", "1");
        rule("sales", "status_cd", true, Map.of("operator", OPERATOR));
        collected("sales", "status_cd", false, "1", "2");
        rule("branch", "branch_no", true, Map.of("operator", OPERATOR));
        collected("branch", "branch_no", false, "10001");

        Selection selection = payloadSource.select(versionId);

        assertThat(selection.leftOut()).isEmpty();
        assertThat(selection.columns()).extracting(Column::name, Column::number).containsExactly(
                tuple("cust_grade", false), tuple("고객등급", false),
                tuple("status_cd", true), tuple("상태", false), tuple("판매상태", true),
                tuple("branch_no", true), tuple("지점번호", true));
    }

    @Test
    @DisplayName("#6 값 상한을 넘는 column 부터 semantic 이름 순으로 뒤의 것이 모두 빠지고, 화면이 읽는 사유도 같다")
    void theValueCapLeavesOutTheColumnPastItAndEveryColumnAfterIt() {
        // 값은 보내는 이름(semantic·물리)마다 센다 — 고객등급 2×2, 상태 2×2, 은행코드 1×2
        DecodingRulePayloadSource capped = new DecodingRulePayloadSource(ruleRepository, paramRepository,
                mappedColumns, profileRepository, valueRepository, 6);
        rule(null, true, Map.of("strength", "3"));
        rule("cust_grade", true, Map.of("operator", OPERATOR));
        collected("cust_grade", false, "VIP", "GOLD");
        rule("status_cd", true, Map.of("operator", OPERATOR));
        collected("status_cd", false, "A", "B");
        // 혼자서는 상한 안에 들지만 앞 column 이 넘었으므로 빠진다
        rule("bank_cd", true, Map.of("operator", OPERATOR));
        collected("bank_cd", false, "B01");

        Selection selection = capped.select(versionId);

        assertThat(selection.columns()).extracting(Column::name).containsExactly("cust_grade", "고객등급");
        assertThat(selection.leftOut().values()).containsExactly(LeaveOut.VALUE_CAP, LeaveOut.VALUE_CAP);
        assertThat(capped.withoutValues(versionId).leftOut()).isEqualTo(selection.leftOut());
    }

    @Test
    @DisplayName("#6 같은 이름 묶음은 상한에서 쪼개지 않는다 — 앞 규칙 하나만으로는 상한 안이어도 묶음 통째로 빠진다")
    void theValueCapLeavesOutAGroupWhole() {
        // 고객등급 1×2 = 2. 묶음은 status_cd 4(합집합) + 상태 2 + 판매상태 2 = 8 이라 2 + 8 이 상한 9 를 넘는다.
        // bank.status_cd 규칙 하나만이면 status_cd 2 + 상태 2 = 4 라 들어가지만, 반만 보내면 status_cd 의 값 목록이 일부만 남는다.
        DecodingRulePayloadSource capped = new DecodingRulePayloadSource(ruleRepository, paramRepository,
                mappedColumns, profileRepository, valueRepository, 9);
        SemanticTable sales = tableRepository.save(SemanticTable.builder()
                .versionId(versionId).universeSourceId(sourceId).name("sales").tableName("sales").build());
        column(sales, "판매상태", "status_cd", ColumnVisibility.INCLUDED);
        rule(null, true, Map.of("strength", "3"));
        rule("cust_grade", true, Map.of("operator", OPERATOR));
        collected("cust_grade", false, "VIP");
        rule("status_cd", true, Map.of("operator", OPERATOR));
        collected("status_cd", false, "1", "2");
        rule("sales", "status_cd", true, Map.of("operator", OPERATOR));
        collected("sales", "status_cd", false, "00001", "00002");

        Selection selection = capped.select(versionId);

        assertThat(selection.columns()).extracting(Column::name).containsExactly("cust_grade", "고객등급");
        assertThat(selection.leftOut().values()).containsExactly(LeaveOut.VALUE_CAP, LeaveOut.VALUE_CAP);
        assertThat(capped.withoutValues(versionId).leftOut()).isEqualTo(selection.leftOut());
    }

    @Test
    @DisplayName("#2 자기 strength 도 켜진 '*' 규칙도 없으면 빠진다 — 꺼진 '*' 규칙은 strength 를 주지 않는다")
    void aColumnRuleWithoutAnyStrengthIsLeftOut() {
        rule(null, false, Map.of("strength", "3"));
        rule("bank_cd", true, Map.of("operator", OPERATOR));
        collected("bank_cd", false, "B01");

        Selection selection = payloadSource.select(versionId);

        assertThat(selection.enabledRules()).isEqualTo(1);
        assertThat(selection.defaultStrength()).isNull();
        assertThat(selection.columns()).isEmpty();
    }

    @Test
    @DisplayName("켜진 규칙이 없으면 아무것도 고르지 않는다")
    void noEnabledRuleSelectsNothing() {
        rule("bank_cd", false, Map.of("strength", "5", "operator", OPERATOR));
        collected("bank_cd", false, "B01");

        assertThat(payloadSource.select(versionId).enabledRules()).isZero();
    }

    @Test
    @DisplayName("판정을 지난 규칙은 목록에 보낸다고 서고, 켜진 답변 본문 규칙도 그렇다 — 빠지거나 꺼진 규칙은 아니다")
    void theListSaysSentForWhatIsHandedOut() throws Exception {
        rule(null, true, Map.of("strength", "3"));
        rule("bank_cd", true, Map.of("strength", "10", "operator", OPERATOR));
        collected("bank_cd", false, "B01");
        rule("acct_type", true, Map.of("operator", OPERATOR));
        orchestratorRule(DecodingRuleKind.CHARSET_PENALTY, true, Map.of("strength", "10", "sets", "HAN"));
        orchestratorRule(DecodingRuleKind.TEMPLATE_GRAMMAR, false, Map.of("strength", "4"));

        AgentState state = new AgentState();
        state.setUserId("tester");
        state.setVersionId(versionId);
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf("tester")).thenReturn(universeId);
        String tool = ToolName.LIST_DECODING_RULES.wire();
        JsonNode rows = JsonMappers.DEFAULT.readTree(new ListDecodingRulesHandler(ruleService, payloadSource,
                settings, null, null).execute(state, tool, Map.of())).path("data").path("rules");

        assertThat(rows).filteredOn(r -> r.path("sent").asBoolean()).extracting(r -> r.has("kind")
                ? r.path("kind").asText() : r.path("column").asText())
                .containsExactlyInAnyOrder("bank.은행코드", "CHARSET_PENALTY");
        assertThat(rows).filteredOn(r -> r.has("leftOut")).singleElement()
                .satisfies(r -> assertThat(r.path("leftOut").asText()).isEqualTo("NO_PROFILE"));
    }

    @Test
    @DisplayName("값을 볼 수 없는 column 은 그 사람의 요청에서 빠지고, 그 이름을 함께 쓰는 column 도 모자란 값 목록으로 실리지 않는다")
    void aColumnThePersonCannotReadTakesItsNameWithIt() {
        SemanticTable account = account();
        column(account, "계좌상태", "status_cd", ColumnVisibility.INCLUDED);
        rule(null, true, Map.of("strength", "3"));
        Long status = rule("status_cd", true, Map.of("operator", OPERATOR));
        collected("status_cd", false, "A");
        Long accountStatus = rule("account", "status_cd", true, Map.of("operator", OPERATOR));
        collected("account", "status_cd", false, "Z");
        rule("bank_cd", true, Map.of("operator", OPERATOR));
        collected("bank_cd", false, "B01");

        assertThat(payloadSource.select(versionId).columns()).extracting(Column::name).contains("status_cd");
        Selection hers = payloadSource.select(versionId, l -> !"account".equals(l.tableName()));

        assertThat(hers.columns()).extracting(Column::name).containsExactly("bank_cd", "은행코드");
        assertThat(hers.leftOut()).isEqualTo(Map.of(accountStatus, LeaveOut.NOT_READABLE,
                status, LeaveOut.NAME_UNCOVERED));
    }

    private SemanticTable account() {
        return tableRepository.save(SemanticTable.builder()
                .versionId(versionId).universeSourceId(sourceId).name("account").tableName("account").build());
    }

    private void column(SemanticTable table, String name, String physical, ColumnVisibility visibility) {
        column(table, name, physical, "varchar", visibility);
    }

    private void column(SemanticTable table, String name, String physical, String type, ColumnVisibility visibility) {
        columnRepository.save(SemanticColumn.builder().versionId(versionId).tableId(table.getTableId())
                .name(name).column(physical).type(type).visibility(visibility).build());
    }

    private Location location(String physicalColumn) {
        return location("bank", physicalColumn);
    }

    private Location location(String table, String physicalColumn) {
        return Location.of(sourceId, null, null, table, physicalColumn);
    }

    // 편집 게이트(DR-C2)를 거치지 않고 둔다 — 쓴 뒤 Semantic Layer 가 바뀌어 target 이 더는 실리지 않는 규칙도 만들어야 한다.
    private Long rule(String physicalColumn, boolean enabled, Map<String, String> params) {
        return rule("bank", physicalColumn, enabled, params);
    }

    private Long rule(String table, String physicalColumn, boolean enabled, Map<String, String> params) {
        Location target = physicalColumn == null ? null : location(table, physicalColumn);
        DecodingRule rule = ruleRepository.save(DecodingRule.builder()
                .universeId(universeId).versionId(versionId)
                .nodeType(NodeType.SQL_AGENT).kind(DecodingRuleKind.VALUE_PENALTY).site(DecodingSite.VALUE)
                .targetSourceId(target == null ? null : target.universeSourceId())
                .targetTableName(target == null ? null : target.tableName())
                .targetColumnName(target == null ? null : target.columnName())
                .targetKey(target == null ? DecodingRule.ANY_TARGET : target.digest())
                .enabled(enabled)
                .build());
        params.forEach((key, value) -> paramRepository.save(DecodingRuleParam.builder()
                .ruleId(rule.getId()).paramKey(key).paramValue(value).build()));
        return rule.getId();
    }

    private void orchestratorRule(DecodingRuleKind kind, boolean enabled, Map<String, String> params) {
        DecodingRule rule = ruleRepository.save(DecodingRule.builder()
                .universeId(universeId).versionId(versionId).nodeType(NodeType.ORCHESTRATOR).kind(kind)
                .site(kind == DecodingRuleKind.CHARSET_PENALTY ? DecodingSite.ANSWER_TEXT : DecodingSite.TEMPLATE)
                .targetKey(DecodingRule.ANY_TARGET).enabled(enabled).build());
        params.forEach((key, value) -> paramRepository.save(DecodingRuleParam.builder()
                .ruleId(rule.getId()).paramKey(key).paramValue(value).build()));
    }

    private Long collected(String physicalColumn, boolean capped, String... values) {
        return collected("bank", physicalColumn, capped, values);
    }

    private Long collected(String table, String physicalColumn, boolean capped, String... values) {
        Long id = profileStore.ensure(universeId, location(table, physicalColumn), OPERATOR).getId();
        List<Object[]> groups = Arrays.stream(values).map(v -> new Object[]{v, 1L}).toList();
        profileStore.recordSuccess(id, new Measured((long) values.length, 0L, groups, capped));
        return id;
    }
}
