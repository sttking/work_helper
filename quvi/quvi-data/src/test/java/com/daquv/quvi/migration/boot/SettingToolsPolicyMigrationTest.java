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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — a Tool Policy stored for the former single setting pair holds for every pair it became: a
 * policy on GetSettings or EditSettings, bare or under a surface name, lands unchanged on the read or card tool of
 * every bundle's pair, the old key goes, and unrelated policies stay. The move runs once.
 *
 * Rule: UX-C3
 */
class SettingToolsPolicyMigrationTest extends BaseIntegrationTest {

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
        startupCorrections.deleteById(SettingToolsPolicyMigration.MARKER_ID);
        startupCorrections.deleteById(SettingToolsPolicyMigration.SCREEN_PAIRS_MARKER_ID);
    }

    @Test
    void aPolicyOnTheFormerPairHoldsForEveryPair() {
        policies.put("EditSettings", ADMIN_ONLY);
        policies.put("quvi-bot:getsettings", ADMIN_ONLY);
        policies.put("ExecuteSql", ADMIN_ONLY);

        migration().run(null);

        assertThat(policies.read().tools()).containsOnlyKeys("EditResources", "EditQuFeed", "EditPipelines",
                "EditProspector", "EditStarterQuestions", "quvi-bot:ReadResources", "quvi-bot:ReadQuFeed",
                "quvi-bot:ReadPipelines", "quvi-bot:ReadProspector", "quvi-bot:ReadStarterQuestions", "ExecuteSql");
        assertThat(policies.read().tools().get("EditPipelines")).isEqualTo(ADMIN_ONLY);
        assertThat(policies.read().tools().get("quvi-bot:ReadQuFeed")).isEqualTo(ADMIN_ONLY);
    }

    @Test
    void aDeploymentThatAlreadySplitCarriesTheResourcesPolicyToTheScreenPairs() {
        corrections.markDone(SettingToolsPolicyMigration.MARKER_ID);
        startupCorrections.deleteById(SettingToolsPolicyMigration.SCREEN_PAIRS_MARKER_ID);
        policies.put("EditResources", ADMIN_ONLY);
        policies.put("EditContext", ADMIN_ONLY);

        migration().run(null);

        assertThat(policies.read().tools()).containsOnlyKeys("EditResources", "EditProspector",
                "EditStarterQuestions", "EditContext");
    }

    @Test
    void aKeySavedAfterTheMoveKeepsItsName() {
        migration().run(null);
        policies.put("EditSettings", ADMIN_ONLY);

        migration().run(null);

        assertThat(policies.read().tools()).containsOnlyKeys("EditSettings");
    }

    private SettingToolsPolicyMigration migration() {
        return new SettingToolsPolicyMigration(policies, corrections, transactionManager);
    }
}
