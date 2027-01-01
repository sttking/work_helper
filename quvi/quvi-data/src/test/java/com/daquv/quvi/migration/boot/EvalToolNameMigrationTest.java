package com.daquv.quvi.migration.boot;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.service.user.UserRoleService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: incident — 2026-12 Agent Test 가 Eval 로 이름을 바꾸면(RunTest → EditEval, Suggest…TestCase → Suggest…EvalCase,
 * 앞서 ReadAgentTest → ReadEval) 운영자가 옛 이름에 건 제한이 고아로 남아 새 도구가 정책 없이(기본 허용으로) 불린다.
 *
 * <p>잠그는 것: 옛 도구 이름으로 저장된 정책은 같은 정책 그대로 새 이름에 걸리고(표면 이름이 붙은 키도 도구 이름만 바뀐다), 무관한
 * 정책은 건드리지 않는다. 옮기기는 한 번이다. 옮기지 못하면 제한이 풀린 채 뜨지 않고 기동이 멈추며 끝났다는 표시도 남지 않는다.
 *
 * Rule: AR-I13, TI-A104
 */
class EvalToolNameMigrationTest extends BaseIntegrationTest {

    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private StartupCorrections corrections;
    @Autowired private UserRoleService userRoleService;
    @Autowired private SettingService settingService;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private CheckpointVersionService versions;
    @Autowired private NamedLock namedLock;
    @Autowired private PlatformTransactionManager transactionManager;

    private ToolPolicyService policies;

    private static final ToolPolicyService.Policy ADMIN_ONLY =
            new ToolPolicyService.Policy(List.of("SYSTEM_ADMIN"), List.of(), List.of(), "관리자만");

    @BeforeEach
    void ownPolicies() {
        policies = new ToolPolicyService(textStoreService, userRoleService, settingService,
                objectMapper, versions, namedLock);
        startupCorrections.deleteById(EvalToolNameMigration.MARKER_ID);
    }

    @Test
    void storedPoliciesFollowTheToolRename() {
        policies.put("RunTest", ADMIN_ONLY);
        policies.put("quvibot:SuggestAddTestCase", ADMIN_ONLY);
        policies.put("suggestdeletetestcase", ADMIN_ONLY);
        policies.put("ReadAgentTest", ADMIN_ONLY);
        policies.put("ListTestRunPage", ADMIN_ONLY);
        policies.put("DeleteNote", ADMIN_ONLY);

        migration().run(null);

        assertThat(policies.read().tools()).containsOnlyKeys("EditEval", "quvibot:SuggestAddEvalCase",
                "SuggestDeleteEvalCase", "ReadEval", "ListEvalRunPage", "DeleteNote");
        assertThat(policies.read().tools().get("EditEval")).isEqualTo(ADMIN_ONLY);
    }

    @Test
    void aPolicyAlreadyOnTheNewNameIsReplacedByTheOldOne() {
        policies.put("EditEval", new ToolPolicyService.Policy(List.of(), List.of(), List.of(), null));
        policies.put("RunTest", ADMIN_ONLY);

        migration().run(null);

        assertThat(policies.read().tools()).containsOnlyKeys("EditEval");
        assertThat(policies.read().tools().get("EditEval")).isEqualTo(ADMIN_ONLY);
    }

    @Test
    void aKeySavedAfterTheMoveKeepsItsName() {
        migration().run(null);
        policies.put("RunTest", ADMIN_ONLY);

        migration().run(null);

        assertThat(policies.read().tools()).containsOnlyKeys("RunTest");
    }

    @Test
    void aFailedMoveStopsStartupAndLeavesNoMarker() {
        ToolPolicyService failing = new ToolPolicyService(textStoreService, userRoleService,
                settingService, objectMapper, versions, namedLock) {
            @Override
            public int renameKeys(UnaryOperator<String> rename) {
                throw new IllegalStateException("Tool Policy 를 읽지 못했습니다");
            }
        };

        assertThatThrownBy(() -> new EvalToolNameMigration(failing, corrections, transactionManager).run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("Tool Policy 를 읽지 못했습니다");
        assertThat(startupCorrections.existsById(EvalToolNameMigration.MARKER_ID)).isFalse();
    }

    private EvalToolNameMigration migration() {
        return new EvalToolNameMigration(policies, corrections, transactionManager);
    }
}
