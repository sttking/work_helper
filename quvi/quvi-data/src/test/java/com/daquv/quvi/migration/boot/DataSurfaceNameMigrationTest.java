package com.daquv.quvi.migration.boot;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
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
 * Purpose: incident — 2026-10-22 데이터 표면 이름({@code quvi-nl2sql} → {@code quvi-data})과 저장 질의 도구 이름이 바뀌면
 * 운영자가 건 제한이 옛 이름에 고아로 남아 새 도구가 정책 없이(기본 허용으로) 불린다.
 *
 * <p>잠그는 것: 옛 표면 이름·옛 도구 이름으로 저장된 정책은 같은 정책 그대로 새 이름에 걸리고, 무관한 정책은 건드리지 않는다.
 * 옮기기는 한 번이다 — 끝난 뒤 저장한 키는 옛 이름과 철자가 같아도 그대로 남는다. 옮기지 못하면 제한이 풀린 채 뜨지 않고
 * 기동이 멈추며, 끝났다는 표시도 남지 않는다.
 *
 * Rule: MSF-IR5
 */
class DataSurfaceNameMigrationTest extends BaseIntegrationTest {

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
        // 기동 때 돈 이 변환이 남긴 표시를 지운다 — 테스트 transaction 이 끝나면 되돌아간다.
        startupCorrections.deleteById(DataSurfaceNameMigration.MARKER_ID);
    }

    @Test
    void storedPoliciesFollowTheSurfaceAndToolRename() {
        policies.put("quvi-nl2sql:ExecuteSql", ADMIN_ONLY);
        policies.put("quvi-nl2sql:SaveQuery", ADMIN_ONLY);
        policies.put("QUVI-NL2SQL:runquery", ADMIN_ONLY);
        policies.put("DeleteQuery", ADMIN_ONLY);
        policies.put("DeleteNote", ADMIN_ONLY);

        migration().run(null);

        assertThat(policies.read().tools()).containsOnlyKeys("quvi-data:ExecuteSql",
                "quvi-data:CreateDataEndpoint", "quvi-data:CallDataEndpoint", "DeleteDataEndpoint", "DeleteNote");
        assertThat(policies.read().tools().get("quvi-data:CreateDataEndpoint")).isEqualTo(ADMIN_ONLY);
    }

    @Test
    void runningAgainMovesNothing() {
        policies.put("quvi-nl2sql:SaveQuery", ADMIN_ONLY);
        DataSurfaceNameMigration migration = migration();
        migration.run(null);

        migration.run(null);

        assertThat(policies.read().tools()).containsOnlyKeys("quvi-data:CreateDataEndpoint");
    }

    @Test
    void aKeySavedAfterTheMoveKeepsItsName() {
        migration().run(null);
        policies.put("quvi-nl2sql:SaveQuery", ADMIN_ONLY);

        migration().run(null);

        assertThat(policies.read().tools()).containsOnlyKeys("quvi-nl2sql:SaveQuery");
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

        assertThatThrownBy(() -> new DataSurfaceNameMigration(failing, corrections, transactionManager).run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("Tool Policy 를 읽지 못했습니다");
        assertThat(startupCorrections.existsById(DataSurfaceNameMigration.MARKER_ID)).isFalse();
    }

    private DataSurfaceNameMigration migration() {
        return new DataSurfaceNameMigration(policies, corrections, transactionManager);
    }
}
