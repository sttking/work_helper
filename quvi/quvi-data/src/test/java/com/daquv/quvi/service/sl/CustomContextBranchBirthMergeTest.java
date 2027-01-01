package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.ConflictCheckResult.ConflictEntry;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.RebaseRequest;
import com.daquv.quvi.dto.sl.RebaseResult;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — <b>universe custom context는 Branch 에서 만들고 지운 것이 merge 로 운영에
 * 간다.</b> 본문·켜기끄기만 건너가고 목록의 증감이 Branch 에 갇히면, 배포 동작을 담는 자리를
 * Branch 에서 채울 수 없다.
 *
 * <p>diff 가 ADDED 에 kind·priority 를 싣는지까지 함께 잠근다 — 그 둘은 비교 대상이 아니라 대상
 * version 에 행을 다시 세우기 위한 값이라, 빠져도 diff 는 멀쩡해 보이고 apply 에서만 조용히 죽는다.
 *
 * <p>main 과 Branch 가 같은 이름을 다른 kind 로 각각 만들었으면 사람이 고른 쪽의 kind 와 적용 조건이 rebase 와 merge 뒤에 선다.
 *
 * Rule: ACC-C10, ACC-I14, SV-C5
 */
class CustomContextBranchBirthMergeTest extends BaseSlIntegrationTest {

    private static final String OWNER = AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY;

    @Autowired private SlVersionDiffService diffService;
    @Autowired private AgentCustomContextService customContextService;
    @Autowired private AgentCustomContextRepository repository;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;

    private LayerVersion version(int v, String branchName) {
        return versionRepository.save(LayerVersion.builder()
                .universeId(universeIdFor(1))
                .version(v).branchName(branchName)
                .status(LayerVersionStatus.ACTIVE).build());
    }

    @Test
    void branchOnlyItem_crossesToMainAsAdded() {
        LayerVersion main = version(1, "main-src");
        LayerVersion branch = version(2, "branch");
        LayerVersion newMain = version(3, "main-new");
        seed(branch.getVersionId(), "마감 규칙", AgentCustomContextKind.SKILL, 3, "마감 이후 값만 신뢰한다.");

        DiffEntry added = customContextEntry(
                diffService.diffVersions(main.getVersionId(), branch.getVersionId()), "마감 규칙");
        assertThat(added.getStatus()).isEqualTo(DiffStatus.ADDED);
        assertThat(changed(added, "kind")).isEqualTo("SKILL");
        assertThat(changed(added, "priority")).isEqualTo("3");

        customContextService.applyDiff(added, newMain.getVersionId());

        AgentCustomContext merged = repository
                .findByVersionIdAndOwnerKeyAndTitle(newMain.getVersionId(), OWNER, "마감 규칙")
                .orElseThrow();
        assertThat(merged.getKind()).isEqualTo(AgentCustomContextKind.SKILL);
        assertThat(merged.getPriority()).isEqualTo(3);
        assertThat(merged.getOwnerType()).isEqualTo(AgentCustomContextOwnerType.UNIVERSE);
        assertThat(textStoreService.read(TextStoreEntityType.AGENT_CUSTOM_CONTEXT,
                String.valueOf(merged.getId()), "body")).isEqualTo("마감 이후 값만 신뢰한다.");
    }

    /** merge 를 두 번 돌려도 같은 이름이 둘로 늘지 않는다 — 이름은 소유자 안에서 유일하다. */
    @Test
    void addedApply_isIdempotent() {
        LayerVersion main = version(11, "main-src");
        LayerVersion branch = version(12, "branch");
        LayerVersion newMain = version(13, "main-new");
        seed(branch.getVersionId(), "중복 금지", AgentCustomContextKind.MEMORY, 0, "한 번만 선다.");

        DiffEntry added = customContextEntry(
                diffService.diffVersions(main.getVersionId(), branch.getVersionId()), "중복 금지");
        customContextService.applyDiff(added, newMain.getVersionId());
        customContextService.applyDiff(added, newMain.getVersionId());

        assertThat(repository.findByVersionIdAndOwnerTypeOrderByPriorityAscIdAsc(
                newMain.getVersionId(), AgentCustomContextOwnerType.UNIVERSE)).hasSize(1);
    }

    @Test
    void itemDroppedInBranch_crossesToMainAsDeleted() {
        LayerVersion main = version(21, "main-src");
        LayerVersion branch = version(22, "branch");
        LayerVersion newMain = version(23, "main-new");
        seed(main.getVersionId(), "옛 지시", AgentCustomContextKind.MEMORY, 0, "이제 쓰지 않는다.");
        AgentCustomContext onNewMain =
                seed(newMain.getVersionId(), "옛 지시", AgentCustomContextKind.MEMORY, 0, "이제 쓰지 않는다.");

        DiffEntry deleted = customContextEntry(
                diffService.diffVersions(main.getVersionId(), branch.getVersionId()), "옛 지시");
        assertThat(deleted.getStatus()).isEqualTo(DiffStatus.DELETED);

        customContextService.applyDiff(deleted, newMain.getVersionId());

        assertThat(repository.findByVersionIdAndOwnerKeyAndTitle(
                newMain.getVersionId(), OWNER, "옛 지시")).isEmpty();
        assertThat(textStoreService.read(TextStoreEntityType.AGENT_CUSTOM_CONTEXT,
                String.valueOf(onNewMain.getId()), "body")).isNullOrEmpty();
    }

    /** Branch 에서 지우고 같은 이름을 다른 kind 로 다시 만들면 운영에도 그 kind 로 선다 — 옛 kind 의 행에 값만 덮지 않는다. */
    @Test
    void recreatedAsAnotherKind_replacesTheRowOnMain() {
        LayerVersion main = version(31, "main-src");
        LayerVersion branch = version(32, "branch");
        LayerVersion newMain = version(33, "main-new");
        seed(main.getVersionId(), "합계 규칙", AgentCustomContextKind.MEMORY, 2, "합계는 맨 아래.");
        AgentCustomContext onNewMain =
                seed(newMain.getVersionId(), "합계 규칙", AgentCustomContextKind.MEMORY, 2, "합계는 맨 아래.");
        AgentCustomContext skill =
                seed(branch.getVersionId(), "합계 규칙", AgentCustomContextKind.SKILL, 2, "합계 행 절차.");
        skill.update(skill.getTitle(), "합계를 물을 때", skill.getPriority());
        repository.saveAndFlush(skill);

        DiffEntry modified = customContextEntry(
                diffService.diffVersions(main.getVersionId(), branch.getVersionId()), "합계 규칙");
        assertThat(changed(modified, "kind")).isEqualTo("SKILL");

        customContextService.applyDiff(modified, newMain.getVersionId());

        AgentCustomContext merged = repository
                .findByVersionIdAndOwnerKeyAndTitle(newMain.getVersionId(), OWNER, "합계 규칙")
                .orElseThrow();
        assertThat(merged.getKind()).isEqualTo(AgentCustomContextKind.SKILL);
        assertThat(merged.getDescription()).isEqualTo("합계를 물을 때");
        assertThat(merged.getPriority()).isEqualTo(2);
        assertThat(textStoreService.read(TextStoreEntityType.AGENT_CUSTOM_CONTEXT,
                String.valueOf(merged.getId()), "body")).isEqualTo("합계 행 절차.");
        assertThat(repository.findById(onNewMain.getId())).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"SKILL, MEMORY, THEIRS", "MEMORY, SKILL, THEIRS", "SKILL, MEMORY, OURS", "MEMORY, SKILL, OURS"})
    void createdOnBothSidesAsDifferentKinds_theChosenKindStandsWithItsCondition(
            AgentCustomContextKind onMain, AgentCustomContextKind onBranch, RebaseRequest.Choice choice) {
        Long universeId = universeIdFor(1);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion first = versionService.createBranchForUniverse(universeId, "kind-a", "a", "tester");
        LayerVersion second = versionService.createBranchForUniverse(universeId, "kind-b", "b", "tester");
        seedWithCondition(first.getVersionId(), onMain, "main 조건");
        mergeService.merge("tester", first.getVersionId());
        seedWithCondition(second.getVersionId(), onBranch, "Branch 조건");

        ConflictEntry conflict = versionService.checkConflicts(second.getVersionId()).getConflicts().get(0);
        assertThat(conflict.getConflictingFields()).containsExactly("kind");
        RebaseRequest.Resolution resolution = new RebaseRequest.Resolution();
        resolution.setEntryKey(conflict.getEntryKey());
        resolution.setField("kind");
        resolution.setChoice(choice);
        assertThat(versionService.rebaseBranch("tester", second.getVersionId(), List.of(resolution)).getStatus())
                .isEqualTo(RebaseResult.Status.APPLIED);

        boolean mainChosen = choice == RebaseRequest.Choice.THEIRS;
        AgentCustomContextKind kind = mainChosen ? onMain : onBranch;
        String condition = kind == AgentCustomContextKind.MEMORY ? null : mainChosen ? "main 조건" : "Branch 조건";
        assertKindAndCondition(second.getVersionId(), kind, condition);

        // Branch 에 다른 변경이 있어야 merge 할 것이 남는다 — main 을 고르면 이 항목의 차이는 사라진다.
        seed(second.getVersionId(), "다른 항목", AgentCustomContextKind.MEMORY, 0, "본문");
        LayerVersion merged = mergeService.merge("tester", second.getVersionId());
        assertKindAndCondition(merged.getVersionId(), kind, condition);
    }

    private void seedWithCondition(Long versionId, AgentCustomContextKind kind, String condition) {
        AgentCustomContext item = seed(versionId, "같은 이름", kind, 0, "같은 본문");
        if (kind == AgentCustomContextKind.SKILL) {
            item.update(item.getTitle(), condition, item.getPriority());
            repository.saveAndFlush(item);
        }
    }

    private void assertKindAndCondition(Long versionId, AgentCustomContextKind kind, String condition) {
        AgentCustomContext item = repository
                .findByVersionIdAndOwnerKeyAndTitle(versionId, OWNER, "같은 이름").orElseThrow();
        assertThat(item.getKind()).isEqualTo(kind);
        assertThat(item.getDescription()).isEqualTo(condition);
        assertThat(textStoreService.read(TextStoreEntityType.AGENT_CUSTOM_CONTEXT,
                String.valueOf(item.getId()), "body")).isEqualTo("같은 본문");
    }

    private AgentCustomContext seed(Long versionId, String title, AgentCustomContextKind kind,
                                    int priority, String body) {
        AgentCustomContext saved = repository.saveAndFlush(AgentCustomContext.builder()
                .versionId(versionId)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(OWNER)
                .kind(kind)
                .title(title)
                .priority(priority)
                .status(AgentCustomContextStatus.ACTIVE)
                .build());
        textStoreService.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT,
                String.valueOf(saved.getId()), "body", body);
        return saved;
    }

    private static DiffEntry customContextEntry(SlDiffResult result, String title) {
        List<DiffEntry> matched = result.getEntries().stream()
                .filter(e -> e.getCategory() == DiffCategory.CUSTOM_CONTEXT)
                .filter(e -> title.equals(e.getName()))
                .toList();
        assertThat(matched).as("custom context diff 항목: " + title).hasSize(1);
        return matched.get(0);
    }

    private static String changed(DiffEntry entry, String field) {
        return entry.getChanges().stream()
                .filter(c -> field.equals(c.getField()))
                .map(SlDiffResult.FieldChange::getNewValue)
                .findFirst().orElse(null);
    }
}
