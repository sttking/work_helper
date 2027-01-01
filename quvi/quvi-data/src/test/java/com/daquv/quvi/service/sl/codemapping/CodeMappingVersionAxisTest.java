package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.dto.codemapping.CodeMappingDto;
import com.daquv.quvi.dto.codemapping.CodeValueDto;
import com.daquv.quvi.dto.sl.ConflictCheckResult.ConflictEntry;
import com.daquv.quvi.dto.sl.ConflictCheckResult.FieldConflict;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.RebaseRequest;
import com.daquv.quvi.dto.sl.RebaseResult;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.dto.sl.SlDiffResult.FieldChange;
import com.daquv.quvi.entity.CodeAutoValue;
import com.daquv.quvi.entity.CodeCollection;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.CodeValue;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.SlReviewFixtures;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.sl.BaseSlIntegrationTest;
import com.daquv.quvi.service.sl.branch.SlReviewService;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingVersionService.Snapshot;
import com.daquv.quvi.service.sl.spec.FieldSpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

/**
 * Purpose: invariant — Code Mapping 의 사람이 쓴 부분(정의·수기 값)은 Semantic Layer version 축에 산다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>Code Mapping 을 건드리지 않은 branch 의 merge 는 main 의 Code Mapping 을 바꾸지 않는다 — fork 뒤에 다른
 *       PR 이 main 의 수기 값을 바꿨어도.</li>
 *   <li>active main 의 Code Mapping 은 직접 고치지 못한다.</li>
 *   <li>branch 에서 고친 수기 값은 diff 항목으로 보이고, merge 를 거쳐서만 main 에 닿는다.</li>
 *   <li>수기 값은 같은 이름의 수집 값을 읽을 때 가린다 — 수집 값은 지워지지 않는다.</li>
 *   <li>수집 값은 같은 쿼리·담당자를 든 version 들이 함께 쓰고, 쿼리를 바꾼 branch 는 그것을 보지 않는다.</li>
 *   <li>revert 는 그 시점의 Code Mapping 을 되살린다.</li>
 *   <li>version 이 지워지면 그 version 의 mapping·수기 값도 지워지고, 함께 쓰는 수집 값은 남는다.</li>
 *   <li>PR 이 고른 mapping 만 main 에 오르고, 항목 되돌리기는 그 mapping 을 main 의 값으로 돌린다.</li>
 *   <li>양쪽이 같은 mapping 을 다르게 고쳤거나 같은 columnHint 로 각각 다른 값을 새로 만들었으면 conflict 이고,
 *       rebase 에서 어느 쪽을 골라도 그 값이 선다. 같은 값으로 새로 만들었으면 conflict 가 아니다.</li>
 *   <li>diff 반영은 수기 값을 통째로 지우고 다시 세우지 않는다 — 남는 값은 제 행(id)을 지킨다.</li>
 *   <li>diff 가 보여주는 칸은 모두 diff 반영이 옮긴다 — 변경 목록에 든 칸만 옮기고, 새로 세우는 mapping 은 모든 칸을
 *       옮긴다. 수집 쿼리와 Operator 만 한 단위다: 쿼리가 옮겨지면 그 Operator 가 함께 오고, 대상의 쿼리가 다르면
 *       Operator 만 옮기지 않는다 — rebase 에서 어느 쪽 쿼리를 골라도 남의 권한으로 돌지 않는다.</li>
 *   <li>설명은 빈 글자로 저장하면 지워진다(null) — 설명이 없던 mapping 을 빈 설명으로 저장해도 diff 항목이 생기지 않는다.</li>
 * </ul>
 *
 * Rule: CM-A9, CM-A11, CM-C7, CM-I1, CM-I12, DL-N5, SV-A1
 */
@DisplayName("Code Mapping 은 version 축에 산다 — 사람이 쓴 부분만")
class CodeMappingVersionAxisTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String HINT = "bank_cd";
    private static final String QUERY = "SELECT name, code_value FROM bank";

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private CodeMappingCrudService crudService;
    @Autowired private CodeMappingService codeMappingService;
    @Autowired private CodeMappingVersionService versionAxis;
    @Autowired private CodeAutoValueStore codeAutoValueStore;
    @Autowired private CodeMappingRepository codeMappingRepository;
    @Autowired private CodeValueRepository codeValueRepository;
    @Autowired private CodeCollectionRepository codeCollectionRepository;
    @Autowired private CodeAutoValueRepository codeAutoValueRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private SlReviewService reviewService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;

    private Long universeId;
    private Long mainId;

    @BeforeEach
    void setUp() {
        universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "initial main");
        Long seedBranch = branch();
        // 단일 column mapping 은 SL 이 싣는 column 일 때만 사전에 실린다.
        SemanticTable model = tableRepository.save(SemanticTable.builder()
                .versionId(seedBranch).universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("bank").tableName("bank").build());
        columnRepository.save(SemanticColumn.builder()
                .versionId(seedBranch).tableId(model.getTableId())
                .name("은행코드").column(HINT).type("varchar").visibility(ColumnVisibility.INCLUDED).build());
        crudService.createMapping("op", CodeMappingDto.builder().columnHint(HINT).build(), seedBranch);
        crudService.createValue(mappingOn(seedBranch).getId(), value("카카오뱅크", "004528"));
        mainId = mergeService.merge("tester", seedBranch).getVersionId();
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Code Mapping 을 안 건드린 branch 의 merge 는 그 사이 main 에 들어간 수기 값을 되돌리지 않는다")
    void untouchedBranchMerge_keepsMainsLaterManualValues() {
        Long idle = branch();
        Long editor = branch();
        crudService.createValue(mappingOn(editor).getId(), value("토스뱅크", "0092"));
        Long afterEditor = mergeService.merge("tester", editor).getVersionId();
        assertThat(manualNames(afterEditor)).containsExactly("카카오뱅크", "토스뱅크");

        Long afterIdle = mergeService.merge("tester", idle).getVersionId();

        assertThat(manualNames(afterIdle)).containsExactly("카카오뱅크", "토스뱅크");
    }

    @Test
    @DisplayName("active main 의 Code Mapping 은 만들지도 고치지도 못한다")
    void activeMain_isNotWritable() {
        Long mainMapping = mappingOn(mainId).getId();

        assertThatThrownBy(() -> crudService.createMapping("op",
                CodeMappingDto.builder().columnHint("card_cd").build(), mainId))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> crudService.createValue(mainMapping, value("토스뱅크", "0092")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> crudService.deleteMapping(mainMapping))
                .isInstanceOf(BusinessException.class);
        assertThat(manualNames(mainId)).containsExactly("카카오뱅크");
    }

    @Test
    @DisplayName("branch 에서 더한 수기 값은 diff 항목으로 보이고 merge 를 거쳐서만 main 에 닿는다")
    void branchEdit_isADiffEntry_andReachesMainOnlyByMerge() {
        Long branch = branch();
        crudService.createValue(mappingOn(branch).getId(), value("토스뱅크", "0092"));

        assertThat(forward(mainId)).doesNotContainKey("토스뱅크");
        SlDiffResult diff = versionService.diffVersions(mainId, branch);
        DiffEntry entry = diff.getEntries().stream()
                .filter(e -> e.getCategory() == DiffCategory.CODE_MAPPING)
                .findFirst().orElseThrow();
        assertThat(entry.getName()).isEqualTo(HINT);
        assertThat(entry.getStatus()).isEqualTo(DiffStatus.MODIFIED);
        assertThat(entry.getChanges()).extracting(FieldChange::getField)
                .containsExactly(CodeMappingVersionService.FIELD_MANUAL_VALUES);

        Long merged = mergeService.merge("tester", branch).getVersionId();

        assertThat(forward(merged)).containsEntry("토스뱅크", List.of("0092"));
    }

    @Test
    @DisplayName("조합 컬럼은 정돈돼 저장되고, branch 에서 바꾸면 diff 항목이며 merge 로만 main 에 닿는다. 비워 저장하면 지운다")
    void combinedColumns_travelThroughDiffAndMerge() {
        Long branch = branch();
        Long mappingId = mappingOn(branch).getId();
        crudService.updateMapping("op", mappingId, CodeMappingDto.builder()
                .combinedColumns(" dbo.BR.BR_CD , ACCT.L_CD\nPRD.S_CD ").build());

        assertThat(mappingOn(branch).getCombinedColumns()).isEqualTo("BR.BR_CD,ACCT.L_CD,PRD.S_CD");
        assertThat(mappingOn(mainId).getCombinedColumns()).isNull();
        DiffEntry entry = versionService.diffVersions(mainId, branch).getEntries().stream()
                .filter(e -> e.getCategory() == DiffCategory.CODE_MAPPING)
                .findFirst().orElseThrow();
        assertThat(entry.getChanges()).extracting(FieldChange::getField)
                .containsExactly(CodeMappingVersionService.FIELD_COMBINED_COLUMNS);

        Long merged = mergeService.merge("tester", branch).getVersionId();
        assertThat(mappingOn(merged).getCombinedColumns()).isEqualTo("BR.BR_CD,ACCT.L_CD,PRD.S_CD");

        Long clearing = branch();
        crudService.updateMapping("op", mappingOn(clearing).getId(), CodeMappingDto.builder().combinedColumns("").build());
        assertThat(mappingOn(clearing).getCombinedColumns()).isNull();
        assertThatThrownBy(() -> crudService.updateMapping("op", mappingOn(clearing).getId(),
                CodeMappingDto.builder().combinedColumns("BR.BR_CD").build()))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("설명은 비워 저장하면 지우고, 설명 없는 mapping 을 비운 설명으로 저장해도 diff 항목이 아니다")
    void emptyDescription_clearsWithoutPhantomDiff() {
        Long untouched = branch();
        crudService.updateMapping("op", mappingOn(untouched).getId(), CodeMappingDto.builder().description("").build());
        assertThat(mappingOn(untouched).getDescription()).isNull();
        assertThat(versionService.diffVersions(mainId, untouched).getEntries())
                .noneMatch(e -> e.getCategory() == DiffCategory.CODE_MAPPING);

        Long described = branch();
        crudService.updateMapping("op", mappingOn(described).getId(),
                CodeMappingDto.builder().description("은행 코드").build());
        Long merged = mergeService.merge("tester", described).getVersionId();

        Long clearing = branch();
        crudService.updateMapping("op", mappingOn(clearing).getId(), CodeMappingDto.builder().description("").build());
        assertThat(mappingOn(clearing).getDescription()).isNull();
        assertThat(mappingOn(merged).getDescription()).isEqualTo("은행 코드");
    }

    @Test
    @DisplayName("branch 에서 만든 mapping 은 ADDED, 지운 mapping 은 DELETED 로 merge 된다")
    void addedAndDeletedMappings_mergeByDiff() {
        Long branch = branch();
        crudService.deleteMapping(mappingOn(branch).getId());
        crudService.createMapping("op", CodeMappingDto.builder().columnHint("card_cd").collectionQuery(QUERY)
                .build(), branch);

        Long merged = mergeService.merge("tester", branch).getVersionId();

        assertThat(codeMappingRepository.findByVersionIdOrderByColumnHint(merged))
                .extracting(CodeMapping::getColumnHint).containsExactly("card_cd");
        assertThat(codeMappingRepository.findByVersionIdAndColumnHint(merged, "card_cd").orElseThrow()
                .getCollectionQuery()).isEqualTo(QUERY);
    }

    @Test
    @DisplayName("수기 값이 같은 이름의 수집 값을 읽을 때 가린다 — 수집 값 행은 남는다")
    void manualHidesAuto_withoutDeletingIt() {
        Long branch = branch();
        crudService.updateMapping("op", mappingOn(branch).getId(),
                CodeMappingDto.builder().collectionQuery(QUERY).collectionOperatorUserId("op").build());
        CodeCollection collection = collected(mappingOn(branch), Map.of("국민은행", "004", "카카오뱅크", "OLD"));

        assertThat(forward(branch)).containsEntry("카카오뱅크", List.of("004528")).containsEntry("국민은행", List.of("004"));
        assertThat(crudService.getValues(mappingOn(branch).getId()))
                .extracting(CodeValueDto::getName, CodeValueDto::getSource)
                .containsExactly(
                        tuple("국민은행", "auto"),
                        tuple("카카오뱅크", "manual"));
        assertThat(codeAutoValueRepository.findByCollectionIdIn(List.of(collection.getId())))
                .extracting(CodeAutoValue::getName).containsExactlyInAnyOrder("국민은행", "카카오뱅크");
    }

    @Test
    @DisplayName("수집 값은 같은 쿼리·담당자를 든 version 들이 함께 보고, 쿼리를 바꾼 branch 는 보지 않는다")
    void collectedValues_areSharedByQueryAndOperator() {
        Long same = branch();
        Long changed = branch();
        for (Long v : List.of(same, changed)) {
            crudService.updateMapping("op", mappingOn(v).getId(),
                    CodeMappingDto.builder().collectionQuery(QUERY).collectionOperatorUserId("op").build());
        }
        collected(mappingOn(same), Map.of("국민은행", "004"));
        crudService.updateMapping("op", mappingOn(changed).getId(),
                CodeMappingDto.builder().collectionQuery(QUERY + " WHERE use_yn = 'Y'").build());

        assertThat(autoNames(same)).containsExactly("국민은행");
        assertThat(autoNames(changed)).isEmpty();
        assertThat(CodeAutoValueStore.fingerprint("op", QUERY))
                .isNotEqualTo(CodeAutoValueStore.fingerprint("other", QUERY));
    }

    @Test
    @DisplayName("revert 는 그 시점의 Code Mapping 을 되살린다 (의도된 동작)")
    void revert_restoresTheOlderMapping() {
        Long branch = branch();
        CodeMapping onBranch = mappingOn(branch);
        Long valueId = codeValueRepository.findByCodeMappingIdOrderByName(onBranch.getId()).get(0).getId();
        crudService.updateValue(valueId, value("카카오뱅크", "090"));
        Long changedMain = mergeService.merge("tester", branch).getVersionId();
        assertThat(forward(changedMain)).containsEntry("카카오뱅크", List.of("090"));

        Long reverted = versionService.revertMain("approver", mainId).getVersionId();

        assertThat(forward(reverted)).containsEntry("카카오뱅크", List.of("004528"));
    }

    @Test
    @DisplayName("version 삭제는 그 version 의 mapping·수기 값을 지우고 함께 쓰는 수집 값은 남긴다")
    void versionDeletion_dropsItsRows_keepsSharedCollection() {
        Long branch = branch();
        crudService.updateMapping("op", mappingOn(branch).getId(),
                CodeMappingDto.builder().collectionQuery(QUERY).collectionOperatorUserId("op").build());
        CodeMapping mapping = mappingOn(branch);
        CodeCollection collection = collected(mapping, Map.of("국민은행", "004"));

        versionService.deleteVersion(branch);

        assertThat(codeMappingRepository.findById(mapping.getId())).isEmpty();
        assertThat(codeValueRepository.findByCodeMappingIdOrderByName(mapping.getId())).isEmpty();
        assertThat(codeAutoValueRepository.countByCollectionId(collection.getId())).isEqualTo(1);
    }

    @Test
    @DisplayName("PR 이 고른 mapping 하나만 main 에 오르고, 저장된 선택은 그 entryKey 로 diff 를 거른다")
    void prSelectionOfOneMapping_carriesOnlyThatMapping() {
        Long branch = branch();
        crudService.createValue(mappingOn(branch).getId(), value("토스뱅크", "0092"));
        crudService.createMapping("op", CodeMappingDto.builder().columnHint("card_cd").build(), branch);
        String chosen = mappingKey(mainId, branch, HINT);

        versionService.openPullRequest(branch, "PR", "d", List.of(chosen));
        assertThat(versionService.checkConflicts(branch).getBranchDiff().getEntries())
                .extracting(DiffEntry::getEntryKey).containsExactly(chosen);
        SlReviewFixtures.approveAsApprover(userRepository, userRoleRepository, reviewService, universeId, branch);
        Long merged = versionService.mergePullRequest("tester", branch).getVersionId();

        assertThat(forward(merged)).containsEntry("토스뱅크", List.of("0092"));
        assertThat(codeMappingRepository.findByVersionIdAndColumnHint(merged, "card_cd")).isEmpty();
    }

    @Test
    @DisplayName("mapping 항목 되돌리기는 수기 값을 main 의 값으로 돌리고 diff 에서 지운다")
    void discardingAMappingEdit_restoresMainsValues() {
        Long branch = branch();
        Long valueId = codeValueRepository.findByCodeMappingIdOrderByName(mappingOn(branch).getId()).get(0).getId();
        crudService.updateValue(valueId, value("카카오뱅크", "999"));

        versionService.discardBranchChanges("tester", branch, List.of(mappingKey(mainId, branch, HINT)));

        assertThat(forward(branch)).containsEntry("카카오뱅크", List.of("004528"));
        assertThat(versionService.diffVersions(mainId, branch).getEntries())
                .noneMatch(e -> e.getCategory() == DiffCategory.CODE_MAPPING);
    }

    @Test
    @DisplayName("수기 값의 diff 반영은 값 단위다 — 그대로인 값과 코드값만 바뀐 값은 그 행이 남는다")
    void applyingManualValueDiff_keepsTheRowsOfValuesItDidNotRemove() {
        Long adder = branch();
        crudService.createValue(mappingOn(adder).getId(), value("국민은행", "004"));
        mergeService.merge("tester", adder);
        Long branch = branch();
        Long mapping = mappingOn(branch).getId();
        Map<String, Long> idsBefore = manualIds(branch);
        crudService.updateValue(idsBefore.get("카카오뱅크"), value("카카오뱅크", "999"));
        crudService.createValue(mapping, value("토스뱅크", "0092"));

        versionService.discardBranchChanges("tester", branch, List.of(mappingKey(currentMain(), branch, HINT)));

        assertThat(codeValueRepository.findByCodeMappingIdOrderByName(mapping))
                .extracting(CodeValue::getId, CodeValue::getName, CodeValue::getCodeValue)
                .containsExactlyInAnyOrder(
                        tuple(idsBefore.get("국민은행"), "국민은행", "004"),
                        tuple(idsBefore.get("카카오뱅크"), "카카오뱅크", "004528"));
    }

    @Test
    @DisplayName("같은 mapping 의 설명을 양쪽이 다르게 고치면 conflict — theirs 는 main 값을, ours 는 Branch 값을 남긴다")
    void sameMappingEditedOnBothSides_isAConflict_resolvedEitherWay() {
        Long takesMain = describedOnBothSides("main 설명", "Branch 설명");
        String key = mappingKey(currentMain(), takesMain, HINT);
        assertThat(versionService.checkConflicts(takesMain).getConflicts()).singleElement()
                .satisfies(c -> assertThat(c.getConflictingFields())
                        .containsExactly(CodeMappingVersionService.FIELD_DESCRIPTION));
        rebase(takesMain, key, CodeMappingVersionService.FIELD_DESCRIPTION, RebaseRequest.Choice.THEIRS);
        assertThat(mappingOn(takesMain).getDescription()).isEqualTo("main 설명");

        Long keepsBranch = describedOnBothSides("main 설명 2", "Branch 설명 2");
        rebase(keepsBranch, key, CodeMappingVersionService.FIELD_DESCRIPTION, RebaseRequest.Choice.OURS);
        Long merged = mergeService.merge("tester", keepsBranch).getVersionId();
        assertThat(mappingOn(merged).getDescription()).isEqualTo("Branch 설명 2");
    }

    @Test
    @DisplayName("같은 columnHint 의 mapping 을 양쪽이 다른 값으로 새로 만들면 conflict, 같은 값이면 통과한다")
    void sameMappingAddedOnBothSides_conflictsOnlyWhenValuesDiffer() {
        Long differs = addedOnBothSides("card_cd", "main 카드", "Branch 카드");
        ConflictEntry conflict = versionService.checkConflicts(differs).getConflicts().get(0);
        assertThat(conflict.getBothAdded()).isTrue();
        assertThat(conflict.getFieldConflicts())
                .extracting(FieldConflict::getField, FieldConflict::getMainValue, FieldConflict::getBranchValue)
                .containsExactly(tuple(CodeMappingVersionService.FIELD_DESCRIPTION, "main 카드", "Branch 카드"));
        assertThatThrownBy(() -> mergeService.merge("tester", differs)).isInstanceOf(BusinessException.class);
        rebase(differs, conflict.getEntryKey(), CodeMappingVersionService.FIELD_DESCRIPTION, RebaseRequest.Choice.OURS);
        Long merged = mergeService.merge("tester", differs).getVersionId();
        assertThat(codeMappingRepository.findByVersionIdAndColumnHint(merged, "card_cd").orElseThrow()
                .getDescription()).isEqualTo("Branch 카드");

        Long agreeing = addedOnBothSides("acct_cd", "계좌", "계좌");
        assertThat(versionService.checkConflicts(agreeing).isHasConflicts()).isFalse();
        Long mergedAgain = mergeService.merge("tester", agreeing).getVersionId();
        assertThat(codeMappingRepository.findByVersionIdOrderByColumnHint(mergedAgain))
                .filteredOn(m -> "acct_cd".equals(m.getColumnHint())).hasSize(1);
    }

    @Test
    @DisplayName("diff 가 보여주는 칸은 빠짐없이 반영된다 — 칸 하나를 반영하면 그 칸만(Operator 는 수집 쿼리를 따라), 새로 세우면 모든 칸이 옮겨진다")
    void everyDiffField_isCarriedByApplyingTheDiff() {
        Long source = branch();
        CodeMapping edited = mappingOn(source);
        edited.replaceDefinition("원본 설명", QUERY, "BR.BR_CD,ACCT.L_CD", "0 0 3 * * *");
        edited.assignOperator("other-op");
        codeMappingRepository.save(edited);
        crudService.createValue(edited.getId(), value("토스뱅크", "0092"));
        Snapshot from = versionAxis.snapshotForDiff(source).get(HINT);
        Snapshot untouched = versionAxis.snapshotForDiff(branch()).get(HINT);

        for (FieldSpec<Snapshot> field : CodeMappingVersionService.DIFF_FIELDS) {
            // 같으면 반영해도 보이지 않는다 — 새 칸을 더했으면 위에서 원본의 그 칸도 바꾼다.
            assertThat(field.getter().apply(from)).as("원본이 바꾸지 않은 칸: %s", field.name())
                    .isNotEqualTo(field.getter().apply(untouched));

            Long target = branch();
            versionAxis.applyDiff(modified(field.name()), target, source);
            // 원본과 대상의 쿼리가 다르다 — 쿼리는 Operator 를 데려오고, Operator 만의 변경은 옮겨지지 않는다.
            Set<String> moved = switch (field.name()) {
                case CodeMappingVersionService.FIELD_COLLECTION_QUERY -> Set.of(
                        CodeMappingVersionService.FIELD_COLLECTION_QUERY, CodeMappingVersionService.FIELD_OPERATOR);
                case CodeMappingVersionService.FIELD_OPERATOR -> Set.of();
                default -> Set.of(field.name());
            };

            Snapshot after = versionAxis.snapshotForDiff(target).get(HINT);
            for (FieldSpec<Snapshot> other : CodeMappingVersionService.DIFF_FIELDS) {
                assertThat(other.getter().apply(after)).as("%s 만 반영했을 때의 %s", field.name(), other.name())
                        .isEqualTo(other.getter().apply(moved.contains(other.name()) ? from : untouched));
            }
        }

        Long recreated = branch();
        crudService.deleteMapping(mappingOn(recreated).getId());
        versionAxis.applyDiff(DiffEntry.builder().category(DiffCategory.CODE_MAPPING).name(HINT)
                .status(DiffStatus.ADDED).build(), recreated, source);
        assertThat(versionAxis.snapshotForDiff(recreated).get(HINT)).isEqualTo(from);
    }

    @Test
    @DisplayName("쿼리만 겹친 conflict 에서 고른 쪽 쿼리는 그 쪽 Operator 를 지킨다 — 다른 쪽 Operator 로 돌지 않는다")
    void resolvingTheCollectionQuery_keepsTheOperatorOfTheChosenSide() {
        // fork 지점의 쿼리는 author-a 의 것이라, Branch 에서 author-a 가 고쳐 쓰면 Operator 변경은 보이지 않는다.
        for (RebaseRequest.Choice choice : RebaseRequest.Choice.values()) {
            Long seed = branch();
            writeQuery("author-a", seed, "SELECT name, code_value FROM fork_" + choice);
            mergeService.merge("tester", seed);
            Long first = branch();
            Long second = branch();
            writeQuery("author-b", first, "SELECT name, code_value FROM main_" + choice);
            mergeService.merge("tester", first);
            writeQuery("author-a", second, "SELECT name, code_value FROM branch_" + choice);

            resolveQuery(second, choice);

            assertQueryAndOperator(second, choice);
        }
    }

    @Test
    @DisplayName("쿼리와 Operator 가 양쪽에서 다 바뀌면 쿼리 하나만 고르게 하고 Operator 는 따라온다")
    void queryAndOperatorBothConflicting_askOnlyForTheQuery() {
        for (RebaseRequest.Choice choice : RebaseRequest.Choice.values()) {
            Long first = branch();
            Long second = branch();
            writeQuery("author-b", first, "SELECT name, code_value FROM main_" + choice);
            mergeService.merge("tester", first);
            writeQuery("author-a", second, "SELECT name, code_value FROM branch_" + choice);

            resolveQuery(second, choice);

            assertQueryAndOperator(second, choice);
        }
    }

    @Test
    @DisplayName("한쪽이 Operator 만 맡고 다른 쪽이 쿼리를 고쳐 쓰면 merge 뒤에도 쿼리를 쓴 사람이 Operator 다")
    void takingOverTheOldQuery_doesNotPutTheNewQueryUnderThatOperator() {
        Long seed = branch();
        writeQuery("author-a", seed, QUERY);
        mergeService.merge("tester", seed);
        Long rewriting = branch();
        Long takingOver = branch();
        writeQuery("author-a", rewriting, QUERY + " WHERE use_yn = 'Y'");
        mergeService.merge("tester", rewriting);
        crudService.updateMapping("author-b", mappingOn(takingOver).getId(),
                CodeMappingDto.builder().collectionOperatorUserId("author-b").build());

        CodeMapping merged = mappingOn(mergeService.merge("tester", takingOver).getVersionId());

        assertThat(merged.getCollectionQuery()).isEqualTo(QUERY + " WHERE use_yn = 'Y'");
        assertThat(merged.getCollectionOperatorUserId()).isEqualTo("author-a");
    }

    @Test
    @DisplayName("한쪽이 쿼리를, 다른 쪽이 Operator 만 바꾸면 어느 쪽이 main 이어도 conflict 가 아니고 쿼리를 쓴 사람이 Operator 다")
    void queryOnOneSideAndOperatorOnTheOther_isNoConflictEitherWay() {
        for (boolean queryOnMain : new boolean[] {true, false}) {
            String rewritten = "SELECT name, code_value FROM rewritten_" + queryOnMain;
            Long seed = branch();
            writeQuery("author-a", seed, "SELECT name, code_value FROM seed_" + queryOnMain);
            mergeService.merge("tester", seed);
            Long onMain = branch();
            Long merged = branch();
            Long rebased = branch();
            changeQueryOrOperator(onMain, queryOnMain, rewritten);
            mergeService.merge("tester", onMain);
            changeQueryOrOperator(merged, !queryOnMain, rewritten);
            changeQueryOrOperator(rebased, !queryOnMain, rewritten);

            assertThat(versionService.checkConflicts(rebased).getConflicts()).isEmpty();
            assertThat(versionService.rebaseBranch("tester", rebased, List.of()).getStatus())
                    .isEqualTo(RebaseResult.Status.APPLIED);
            Long newMain = mergeService.merge("tester", merged).getVersionId();

            for (Long version : List.of(rebased, newMain)) {
                assertThat(mappingOn(version))
                        .extracting(CodeMapping::getCollectionQuery, CodeMapping::getCollectionOperatorUserId)
                        .containsExactly(rewritten, "author-b");
            }
        }
    }

    @Test
    @DisplayName("양쪽이 같은 쿼리를 각자 쓰면 Operator 만 고르고, 고른 Operator 가 선다")
    void sameQueryWrittenByBoth_asksForTheOperator() {
        for (RebaseRequest.Choice choice : RebaseRequest.Choice.values()) {
            String query = "SELECT name, code_value FROM same_" + choice;
            Long first = branch();
            Long second = branch();
            writeQuery("author-b-" + choice, first, query);
            mergeService.merge("tester", first);
            writeQuery("author-a-" + choice, second, query);
            ConflictEntry conflict = versionService.checkConflicts(second).getConflicts().get(0);
            assertThat(conflict.getConflictingFields()).containsExactly(CodeMappingVersionService.FIELD_OPERATOR);

            rebase(second, conflict.getEntryKey(), CodeMappingVersionService.FIELD_OPERATOR, choice);

            assertThat(mappingOn(second).getCollectionOperatorUserId())
                    .isEqualTo((choice == RebaseRequest.Choice.OURS ? "author-a-" : "author-b-") + choice);
        }
    }

    private void writeQuery(String author, Long version, String query) {
        crudService.updateMapping(author, mappingOn(version).getId(),
                CodeMappingDto.builder().collectionQuery(query).build());
    }

    /** author-b 가 쿼리를 고쳐 쓰거나, author-c 가 있던 쿼리의 Operator 만 맡는다. */
    private void changeQueryOrOperator(Long version, boolean query, String rewritten) {
        if (query) {
            writeQuery("author-b", version, rewritten);
        } else {
            crudService.updateMapping("author-c", mappingOn(version).getId(),
                    CodeMappingDto.builder().collectionOperatorUserId("author-c").build());
        }
    }

    private void resolveQuery(Long branch, RebaseRequest.Choice choice) {
        ConflictEntry conflict = versionService.checkConflicts(branch).getConflicts().get(0);
        assertThat(conflict.getConflictingFields()).containsExactly(CodeMappingVersionService.FIELD_COLLECTION_QUERY);
        rebase(branch, conflict.getEntryKey(), CodeMappingVersionService.FIELD_COLLECTION_QUERY, choice);
    }

    private void assertQueryAndOperator(Long version, RebaseRequest.Choice choice) {
        boolean ours = choice == RebaseRequest.Choice.OURS;
        assertThat(mappingOn(version)).extracting(CodeMapping::getCollectionQuery, CodeMapping::getCollectionOperatorUserId)
                .containsExactly("SELECT name, code_value FROM " + (ours ? "branch_" : "main_") + choice,
                        ours ? "author-a" : "author-b");
    }

    private static DiffEntry modified(String field) {
        return DiffEntry.builder().category(DiffCategory.CODE_MAPPING).name(HINT).status(DiffStatus.MODIFIED)
                .changes(List.of(FieldChange.builder().field(field).build())).build();
    }

    /** 같은 main 에서 갈라진 둘 중 하나가 설명을 고쳐 먼저 merge 되고, 남은 Branch 가 같은 칸을 다르게 고친다. */
    private Long describedOnBothSides(String mainDescription, String branchDescription) {
        Long first = branch();
        Long second = branch();
        crudService.updateMapping("op", mappingOn(first).getId(),
                CodeMappingDto.builder().description(mainDescription).build());
        mergeService.merge("tester", first);
        crudService.updateMapping("op", mappingOn(second).getId(),
                CodeMappingDto.builder().description(branchDescription).build());
        return second;
    }

    private Long addedOnBothSides(String columnHint, String mainDescription, String branchDescription) {
        Long first = branch();
        Long second = branch();
        crudService.createMapping("op", CodeMappingDto.builder().columnHint(columnHint)
                .description(mainDescription).build(), first);
        mergeService.merge("tester", first);
        crudService.createMapping("op", CodeMappingDto.builder().columnHint(columnHint)
                .description(branchDescription).build(), second);
        return second;
    }

    private void rebase(Long branch, String entryKey, String field, RebaseRequest.Choice choice) {
        RebaseRequest.Resolution resolution = new RebaseRequest.Resolution();
        resolution.setEntryKey(entryKey);
        resolution.setField(field);
        resolution.setChoice(choice);
        assertThat(versionService.rebaseBranch("tester", branch, List.of(resolution)).getStatus())
                .isEqualTo(RebaseResult.Status.APPLIED);
    }

    private Long currentMain() {
        return versionService.getMainVersionForUniverse(universeId).getVersionId();
    }

    private String mappingKey(Long from, Long to, String columnHint) {
        return versionService.diffVersions(from, to).getEntries().stream()
                .filter(e -> e.getCategory() == DiffCategory.CODE_MAPPING && columnHint.equals(e.getName()))
                .findFirst().orElseThrow().getEntryKey();
    }

    // ===== helpers =====

    private Long branch() {
        return versionService.createBranchForUniverse(universeId,
                "cm-" + UUID.randomUUID().toString().substring(0, 8), "code mapping", "tester").getVersionId();
    }

    private CodeMapping mappingOn(Long versionId) {
        return codeMappingRepository.findByVersionIdAndColumnHint(versionId, HINT).orElseThrow();
    }

    private static CodeValueDto value(String name, String code) {
        return CodeValueDto.builder().name(name).codeValue(code).build();
    }

    private List<String> manualNames(Long versionId) {
        return codeValueRepository.findByCodeMappingIdOrderByName(mappingOn(versionId).getId()).stream()
                .map(CodeValue::getName).toList();
    }

    private Map<String, Long> manualIds(Long versionId) {
        return codeValueRepository.findByCodeMappingIdOrderByName(mappingOn(versionId).getId()).stream()
                .collect(Collectors.toMap(CodeValue::getName, CodeValue::getId));
    }

    private Map<String, List<String>> forward(Long versionId) {
        return codeMappingService.loadCodeMappingsByVersion(versionId).getOrDefault(HINT, Map.of());
    }

    private List<String> autoNames(Long versionId) {
        return codeAutoValueStore.effectiveValues(mappingOn(versionId)).stream()
                .filter(v -> CodeAutoValueStore.AUTO.equals(v.getSource()))
                .map(CodeValueDto::getName).toList();
    }

    /** 수집이 고객 DB 에 나가는 길 대신 그 결과를 함께 쓰는 자리에 바로 심는다. */
    private CodeCollection collected(CodeMapping mapping, Map<String, String> rows) {
        CodeCollection collection = codeCollectionRepository.saveAndFlush(CodeCollection.builder()
                .universeId(universeId)
                .queryFingerprint(CodeAutoValueStore.fingerprintOf(mapping))
                .build());
        rows.forEach((name, code) -> codeAutoValueRepository.saveAndFlush(CodeAutoValue.builder()
                .collectionId(collection.getId()).name(name).codeValue(code).build()));
        return collection;
    }
}
