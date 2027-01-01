package com.daquv.quvi;

import com.daquv.quvi.agent.tool.settings.SettingArea;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.migration.boot.CustomContextNodesBackfill;
import com.daquv.quvi.migration.boot.CustomContextPlacementColumnsMigration;
import com.daquv.quvi.migration.boot.SchemaLinkingNodeRenameMigration;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScopes;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 사람 소유(USER) custom context 와 그 커밋을 쓰는 곳은 quring 하나다. quvi-data 에서 그 표를 쓰는 자리는 아래
 * 목록뿐이고, 항목을 id 로 짚는 쓰기는 최고 관리자가 불러도 사람의 항목을 찾지 못한다. 쓰는 자리가 다시 생기면 여기서 걸린다.
 * 읽는 자리도 없다: 계정 삭제의 정리와 기동 변환 말고는 사람을 소유자로 부르지 않는다.
 *
 * Rule: ACC-A9
 */
class PersonalContextIsWrittenByQuringOnlyTest extends BaseIntegrationTest {

    private static final String BODY = "body";

    @Autowired private AgentCustomContextService service;
    @Autowired private AgentCustomContextRepository repository;
    @Autowired private TextStoreService texts;
    @Autowired private List<SettingArea> areas;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theTableAndTheCommitsAreWrittenOnlyFromTheListedPlaces() {
        JavaClasses classes = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.daquv.quvi");
        Set<String> rows = new TreeSet<>();
        Set<String> placements = new TreeSet<>();
        Set<String> commits = new TreeSet<>();
        classes.forEach(type -> {
            type.getMethodCallsFromSelf().stream().filter(PersonalContextIsWrittenByQuringOnlyTest::writesRows)
                    .forEach(call -> rows.add(type.getSimpleName()));
            type.getMethodCallsFromSelf().stream()
                    .filter(call -> call.getTargetOwner().isEquivalentTo(CustomContextScopes.class)
                            && call.getName().equals("set") && !type.isEquivalentTo(CustomContextScopes.class))
                    .forEach(call -> placements.add(type.getSimpleName()));
            type.getFieldAccessesFromSelf().stream()
                    .filter(a -> a.getTarget().getName().equals(TextStoreEntityType.CUSTOM_CONTEXT_COMMIT.name())
                            && !type.isEquivalentTo(TextStoreEntityType.class))
                    .forEach(a -> commits.add(type.getSimpleName() + "#" + a.getOrigin().getName()));
        });

        // 기동 변환은 옛 모양의 값을 지금 모양으로 옮길 뿐이다.
        assertThat(rows).containsExactlyInAnyOrder(AgentCustomContextService.class.getSimpleName(),
                CustomContextScopes.class.getSimpleName(), CustomContextPlacementColumnsMigration.class.getSimpleName());
        assertThat(placements).containsExactlyInAnyOrder(AgentCustomContextService.class.getSimpleName(),
                CustomContextNodesBackfill.class.getSimpleName());
        assertThat(commits).containsExactlyInAnyOrder(
                AgentCustomContextService.class.getSimpleName() + "#purgeForUserDeletion",
                SchemaLinkingNodeRenameMigration.class.getSimpleName() + "#renameStoredText");
    }

    @Test
    void onlyTheCleanupAndTheStartupConversionsNameAPersonAsTheOwner() {
        Set<String> readers = new TreeSet<>();
        new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.daquv.quvi").forEach(type -> type.getFieldAccessesFromSelf().stream()
                        .filter(a -> a.getTargetOwner().isEquivalentTo(AgentCustomContextOwnerType.class)
                                && a.getTarget().getName().equals(AgentCustomContextOwnerType.USER.name())
                                && !type.isEquivalentTo(AgentCustomContextOwnerType.class))
                        .forEach(a -> readers.add(type.getSimpleName() + "#" + a.getOrigin().getName())));

        assertThat(readers).hasSize(3).contains(AgentCustomContextService.class.getSimpleName() + "#purgeForUserDeletion")
                .anyMatch(r -> r.startsWith(CustomContextPlacementColumnsMigration.class.getSimpleName() + "#"))
                .anyMatch(r -> r.startsWith(CustomContextNodesBackfill.class.getSimpleName() + "#"));
    }

    @Test
    void noWriteReachesAPersonsItemByItsId_andNothingOfItChanges() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        String me = UserFixtures.createAdminUser().getUserId();
        AgentCustomContext own = person(me);
        AgentCustomContext others = person("someone-else");
        Set<AgentType> types = Set.of(AgentType.NL2SQL);
        Set<NodeType> nodes = Set.of(NodeType.SQL_AGENT);

        for (AgentCustomContext item : List.of(own, others)) {
            Long id = item.getId();
            Map<String, ThrowingCallable> writes = new LinkedHashMap<>();
            writes.put("updateContent", () -> service.updateContent(id, "바꿈", null));
            writes.put("updateContentTrusted", () -> service.updateContentTrusted(id, "바꿈", null));
            writes.put("rename", () -> service.updateContentTrusted(id, "새 이름", "바꿈", null));
            writes.put("setActive", () -> service.setActive(id, false));
            writes.put("updateScope", () -> service.updateScope(id, types, nodes));
            writes.put("delete", () -> service.delete(id));
            writes.put("deleteTrusted", () -> service.deleteTrusted(id));
            writes.forEach((name, write) -> assertThatThrownBy(write).as("%s of %s", name, item.getOwnerKey())
                    .isInstanceOf(BusinessException.class));

            AgentCustomContext after = repository.findById(id).orElseThrow();
            assertThat(after.getTitle()).isEqualTo("표기");
            assertThat(after.isActive()).isTrue();
            assertThat(texts.read(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(id), BODY)).isEqualTo("정수로");
        }
    }

    @Test
    void noSettingAreaOpensAPersonsItems() {
        assertThat(areas).extracting(SettingArea::name).isNotEmpty()
                .doesNotContain("personalContext", "myContext");
    }

    private AgentCustomContext person(String owner) {
        AgentCustomContext item = repository.saveAndFlush(AgentCustomContext.builder()
                .ownerType(AgentCustomContextOwnerType.USER).ownerKey(owner).kind(AgentCustomContextKind.MEMORY)
                .title("표기").status(AgentCustomContextStatus.ACTIVE).priority(0).build());
        texts.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(item.getId()), BODY, "정수로");
        return item;
    }

    private static boolean writesRows(JavaMethodCall call) {
        return call.getTargetOwner().isEquivalentTo(AgentCustomContextRepository.class)
                && call.getName().matches("(save|delete|remove|insert|update|set|place|clear).*");
    }
}
