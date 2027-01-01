package com.daquv.quvi.service.decoding;

import com.daquv.quvi.dto.columnprofile.ColumnProfileSummaryDto;
import com.daquv.quvi.dto.decoding.DecodingRuleDto;
import com.daquv.quvi.dto.decoding.DecodingRuleTargetDto;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.dto.sl.SlDiffResult.FieldChange;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.DecodingRule;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.DecodingRuleParamRepository;
import com.daquv.quvi.repository.DecodingRuleRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.columnprofile.ColumnProfileQueryService;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets;
import com.daquv.quvi.service.sl.BaseSlIntegrationTest;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

/**
 * Purpose: invariant — Decoding Rule 과 그 설정은 Semantic Layer version 축에 산다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>fork 는 규칙과 설정을 새 행으로 복사한다 — branch 에서 고쳐도 main 의 행은 그대로다.</li>
 *   <li>branch 의 변경은 규칙 하나씩 diff 항목으로 오르고, merge 는 그 항목만 반영한다 — 규칙을 건드리지 않은 branch 의
 *       merge 는 그 사이 main 에 오른 strength 를 되돌리지 않는다.</li>
 *   <li>규칙의 diff 이름은 target 의 소스까지 든다 — target 을 다른 소스의 같은 이름 column 으로 옮기면 그 이동이 main 에
 *       오른다.</li>
 *   <li>version 이 지워지면 그 version 의 규칙과 설정도 지워진다.</li>
 *   <li>규칙은 Physical Column 을 지목한다 — semantic table·column 이름을 바꿔도 규칙·diff 이름·profile 키는 그대로이고, 규칙이
 *       내보이는 semantic 이름만 새 이름을 따른다.</li>
 * </ul>
 *
 * Rule: DR-I1, DR-A4, CP-A1
 */
@DisplayName("Decoding Rule 은 version 축에 산다")
class DecodingRuleVersionAxisTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String WRITER = "dr-axis-writer";
    private static final String TARGET = "bank.bank_cd";
    private static final long OTHER_DB_CONN_ID = 3L;

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private DecodingRuleService ruleService;
    @Autowired private DecodingRuleRepository ruleRepository;
    @Autowired private DecodingRuleParamRepository paramRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UniverseSourceRepository universeSourceRepository;
    @Autowired private ColumnProfileTargets profileTargets;
    @Autowired private ColumnProfileQueryService profileQueryService;

    private Long universeId;
    private Long sourceId;
    private Long mainId;

    @BeforeEach
    void setUp() {
        userRepository.save(UserFixtures.createUser(WRITER));
        universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "initial main");
        Long seed = branch();
        sourceId = universeSourceIdFor(DB_CONN_ID);
        SemanticTable table = tableRepository.save(SemanticTable.builder()
                .versionId(seed).universeSourceId(sourceId)
                .name("bank").tableName("bank").build());
        columnRepository.save(SemanticColumn.builder()
                .versionId(seed).tableId(table.getTableId())
                .name("은행코드").column("bank_cd").type("varchar").visibility(ColumnVisibility.INCLUDED).build());
        ruleService.create(WRITER, rule(null, Map.of("strength", "3")), seed);
        ruleService.create(WRITER, rule(target(), Map.of("strength", "8")), seed);
        mainId = mergeService.merge("tester", seed).getVersionId();
    }

    @Test
    @DisplayName("fork 는 규칙과 설정을 새 행으로 복사하고, branch 의 수정은 main 의 행을 바꾸지 않는다")
    void fork_copiesRulesAndParamsAsNewRows() {
        Long branch = branch();

        assertThat(params(branch)).isEqualTo(params(mainId));
        assertThat(ids(branch)).doesNotContainAnyElementsOf(ids(mainId));

        ruleService.update(WRITER, ruleOn(branch, TARGET).getId(), rule(target(), Map.of("strength", "10")));

        assertThat(params(mainId).get(TARGET)).containsEntry("strength", "8");
        assertThat(params(branch).get(TARGET)).containsEntry("strength", "10");
    }

    @Test
    @DisplayName("branch 의 변경은 규칙 하나씩 diff 로 오르고 merge 가 그것만 반영한다")
    void merge_appliesPerRuleDiff() {
        Long idle = branch();
        Long editor = branch();
        ruleService.update(WRITER, ruleOn(editor, TARGET).getId(), rule(target(), Map.of("strength", "10")));
        ruleService.update(WRITER, ruleOn(editor, "*").getId(),
                DecodingRuleDto.builder().enabled(false).params(Map.of("strength", "3")).build());

        List<DiffEntry> entries = versionService.diffVersions(mainId, editor).getEntries().stream()
                .filter(e -> e.getCategory() == DiffCategory.DECODING_RULE).toList();
        assertThat(entries).extracting(DiffEntry::getName, DiffEntry::getStatus).containsExactlyInAnyOrder(
                tuple("SQL_AGENT|VALUE_PENALTY|VALUE|*", DiffStatus.MODIFIED),
                tuple("SQL_AGENT|VALUE_PENALTY|VALUE|" + sourceId + ":" + TARGET, DiffStatus.MODIFIED));
        assertThat(entries).filteredOn(e -> e.getName().endsWith(TARGET)).singleElement()
                .satisfies(e -> assertThat(e.getChanges()).extracting(FieldChange::getField)
                        .containsExactly(DecodingRuleVersionService.FIELD_PARAMS));

        Long afterEditor = mergeService.merge("tester", editor).getVersionId();
        assertThat(params(afterEditor).get(TARGET)).containsEntry("strength", "10");
        assertThat(ruleOn(afterEditor, "*").isEnabled()).isFalse();

        // 규칙을 건드리지 않은 branch 는 diff 에 규칙 항목이 없어, merge 가 그 사이 main 에 오른 값을 되돌리지 않는다.
        Long afterIdle = mergeService.merge("tester", idle).getVersionId();
        assertThat(params(afterIdle).get(TARGET)).containsEntry("strength", "10");
        assertThat(ruleOn(afterIdle, "*").isEnabled()).isFalse();
    }

    @Test
    @DisplayName("branch 에서 지운 규칙은 DELETED, 만든 규칙은 ADDED 로 merge 된다")
    void addedAndDeletedRules_mergeByDiff() {
        Long branch = branch();
        ruleService.delete(ruleOn(branch, TARGET).getId());
        ruleService.update(WRITER, ruleOn(branch, "*").getId(), rule(null, Map.of("strength", "0")));

        Long merged = mergeService.merge("tester", branch).getVersionId();

        assertThat(params(merged)).containsOnlyKeys("*");
        assertThat(params(merged).get("*")).containsEntry("strength", "0");
    }

    @Test
    @DisplayName("target 을 다른 소스의 같은 이름 column 으로 옮긴 규칙은 DELETED·ADDED 로 올라 main 도 옮긴다")
    void retargetToAnotherSource_reachesMain() {
        Long branch = branch();
        Long otherSourceId = universeSourceRepository.save(UniverseSource.builder()
                .universeId(universeId).sourceKind(UniverseSourceKind.DB).sourceId(OTHER_DB_CONN_ID)
                .build()).getUniverseSourceId();
        SemanticTable other = tableRepository.save(SemanticTable.builder()
                .versionId(branch).universeSourceId(otherSourceId)
                .name("bank_branch").tableName("bank").build());
        columnRepository.save(SemanticColumn.builder()
                .versionId(branch).tableId(other.getTableId())
                .name("지점은행코드").column("bank_cd").type("varchar").visibility(ColumnVisibility.INCLUDED).build());
        ruleService.update(WRITER, ruleOn(branch, TARGET).getId(), rule(
                new DecodingRuleTargetDto(otherSourceId, null, null, "bank", "bank_cd"), Map.of("strength", "8")));

        assertThat(versionService.diffVersions(mainId, branch).getEntries())
                .filteredOn(e -> e.getCategory() == DiffCategory.DECODING_RULE)
                .extracting(DiffEntry::getName, DiffEntry::getStatus).containsExactlyInAnyOrder(
                        tuple("SQL_AGENT|VALUE_PENALTY|VALUE|" + sourceId + ":" + TARGET, DiffStatus.DELETED),
                        tuple("SQL_AGENT|VALUE_PENALTY|VALUE|" + otherSourceId + ":" + TARGET, DiffStatus.ADDED));

        Long merged = mergeService.merge("tester", branch).getVersionId();
        assertThat(ruleRepository.findByVersionIdOrderByIdAsc(merged)).filteredOn(r -> !r.isAnyTarget())
                .extracting(DecodingRule::getTargetSourceId).containsExactly(otherSourceId);
    }

    @Test
    @DisplayName("version 을 지우면 그 version 의 규칙과 설정도 지워진다")
    void versionDelete_removesRulesAndParams() {
        Long branch = branch();
        List<Long> ruleIds = ids(branch);
        assertThat(paramRepository.findByRuleIdIn(ruleIds)).isNotEmpty();

        versionService.deleteVersion(branch);

        assertThat(ruleRepository.findByVersionIdOrderByIdAsc(branch)).isEmpty();
        assertThat(paramRepository.findByRuleIdIn(ruleIds)).isEmpty();
        assertThat(params(mainId)).containsOnlyKeys("*", TARGET);
    }

    @Test
    @DisplayName("semantic 이름을 바꿔도 규칙은 같은 Physical Column 을 지목하고, semanticName 만 새 이름을 따른다")
    void semanticRename_keepsTheRule() {
        Long branch = branch();
        DecodingRule before = ruleOn(branch, TARGET);
        String profileKeyBefore = profileTargets.forRule(before.getId()).profileKey();

        SemanticTable table = tableRepository.findByVersionIdOrderByNameAsc(branch).get(0);
        table.update("은행", null, null, null, null);
        tableRepository.save(table);
        SemanticColumn column = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(branch, table.getTableId())
                .get(0);
        column.update("은행코드값", null, null, null, null);
        columnRepository.save(column);

        DecodingRuleDto after = ruleService.list(branch).stream()
                .filter(d -> TARGET.equals(d.getPhysicalName())).findFirst().orElseThrow();
        assertThat(after.getId()).isEqualTo(before.getId());
        assertThat(after.getTargetKey()).isEqualTo(before.getTargetKey());
        assertThat(after.getTarget()).isEqualTo(target());
        assertThat(after.getSemanticName()).isEqualTo("은행.은행코드값");
        assertThat(profileTargets.forRule(before.getId()).profileKey()).isEqualTo(profileKeyBefore);
        assertThat(profileQueryService.summaries(branch)).singleElement().satisfies(p -> {
            assertThat(p.getTarget()).isEqualTo(TARGET);
            assertThat(p.getSemanticName()).isEqualTo("은행.은행코드값");
            assertThat(p.isResolved()).isTrue();
        });
        // main 은 옛 이름을 그대로 낸다 — 이름은 규칙에 적히지 않고 version 마다 그때 찾는다.
        assertThat(ruleService.list(mainId)).filteredOn(d -> TARGET.equals(d.getPhysicalName()))
                .extracting(DecodingRuleDto::getSemanticName).containsExactly("bank.은행코드");
        // 이름 바꾸기는 규칙의 변경이 아니다
        assertThat(versionService.diffVersions(mainId, branch).getEntries())
                .noneMatch(e -> e.getCategory() == DiffCategory.DECODING_RULE);
    }

    @Test
    @DisplayName("싣는 semantic column 이 빠진 version 에서 규칙은 남되 semanticName 이 없다")
    void unmappedOnTheVersion_keepsTheRuleWithoutSemanticName() {
        Long branch = branch();
        SemanticTable table = tableRepository.findByVersionIdOrderByNameAsc(branch).get(0);
        SemanticColumn column = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(branch, table.getTableId())
                .get(0);
        column.update(null, ColumnVisibility.EXCLUDED, null, null, null);
        columnRepository.save(column);

        assertThat(ruleService.list(branch)).extracting(DecodingRuleDto::getPhysicalName, DecodingRuleDto::getSemanticName)
                .containsExactly(tuple(null, null), tuple(TARGET, null));
        assertThat(profileQueryService.summaries(branch)).extracting(ColumnProfileSummaryDto::isResolved)
                .containsExactly(false);
    }

    // ===== helpers =====

    private Long branch() {
        return versionService.createBranchForUniverse(universeId,
                "dr-" + UUID.randomUUID().toString().substring(0, 8), "decoding rule", "tester").getVersionId();
    }

    private DecodingRule ruleOn(Long versionId, String physicalName) {
        return ruleRepository.findByVersionIdOrderByIdAsc(versionId).stream()
                .filter(r -> physicalName.equals(nameOf(r))).findFirst().orElseThrow();
    }

    private static String nameOf(DecodingRule rule) {
        return rule.isAnyTarget() ? "*" : ColumnProfileTargets.Location.of(rule).display();
    }

    private List<Long> ids(Long versionId) {
        return ruleRepository.findByVersionIdOrderByIdAsc(versionId).stream().map(DecodingRule::getId).toList();
    }

    private Map<String, Map<String, String>> params(Long versionId) {
        return ruleService.list(versionId).stream()
                .collect(Collectors.toMap(d -> d.getPhysicalName() == null ? "*" : d.getPhysicalName(),
                        DecodingRuleDto::getParams));
    }

    private DecodingRuleTargetDto target() {
        return new DecodingRuleTargetDto(sourceId, null, null, "bank", "bank_cd");
    }

    private static DecodingRuleDto rule(DecodingRuleTargetDto target, Map<String, String> params) {
        return DecodingRuleDto.builder().target(target).params(params).build();
    }
}
