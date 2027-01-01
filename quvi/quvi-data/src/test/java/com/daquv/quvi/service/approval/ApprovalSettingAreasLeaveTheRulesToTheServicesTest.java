package com.daquv.quvi.service.approval;

import com.daquv.quvi.entity.CustomRole;
import com.daquv.quvi.agent.tool.settings.ApprovalRulesSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingEdit;
import com.daquv.quvi.agent.tool.settings.SettingPlan;
import com.daquv.quvi.agent.tool.settings.SettingRefusal;
import com.daquv.quvi.agent.tool.settings.SettingScope;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.exception.ApprovalRefusal;
import com.daquv.quvi.exception.ApprovalRefusalException;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — what the Approval Rules area of the agent does, it does through the same service as the screen, so an
 * External rule cannot be set where the deployment has no endpoint and another Universe's rules are out of reach — each
 * refused on the press by the service, not by a copy of the rule in the area.
 *
 * Rule: AP-I2
 */
class ApprovalSettingAreasLeaveTheRulesToTheServicesTest extends ApprovalIntegrationTest {

    @Autowired private CustomRoleService customRoleService;
    @Autowired private ApprovalRuleService ruleService;

    private ApprovalRulesSettingArea ruleArea() {
        return new ApprovalRulesSettingArea(ruleService, customRoleService);
    }

    private static SettingScope scope(String userId, Long universeId) {
        return new SettingScope(userId, universeId, null);
    }

    private static SettingEdit edit(String op, String id, Map<String, Object> values) {
        return new SettingEdit(op, id, values);
    }

    private String universeAdmin(Long universeId) {
        String userId = person(universeId, QuviRole.UNIVERSE_ADMIN);
        actAs(userId, QuviRole.UNIVERSE_ADMIN);
        return userId;
    }

    @Test
    void anApprovalRuleLeftOutFieldsKeepTheRulesValuesAndTheCardShowsOnlyWhatChanges() {
        Long universeId = universe();
        String admin = universeAdmin(universeId);
        SettingScope scope = scope(admin, universeId);
        CustomRole role = customRole("deciders");
        ruleArea().apply(scope, edit(SettingEdit.UPDATE, "MASKING_RELEASE", Map.of("source", "BUILT_IN",
                "approverKind", "CUSTOM_ROLE", "customRoleId", role.getCustomRoleId(), "maxDays", 7)), Map.of());

        SettingPlan plan = ruleArea().plan(scope, edit(SettingEdit.UPDATE, "masking_release", Map.of("maxDays", 30)));
        ruleArea().apply(scope, edit(SettingEdit.UPDATE, "MASKING_RELEASE", Map.of("maxDays", 30)), Map.of());

        assertThat(plan.changes()).singleElement().satisfies(c -> {
            assertThat(c.target()).isEqualTo("maxDays");
            assertThat(c.from()).isEqualTo("7");
            assertThat(c.to()).isEqualTo("30");
        });
        assertThat(rules.findByUniverseIdOrderByActionAsc(universeId)).singleElement().satisfies(r -> {
            assertThat(r.getMaxDays()).isEqualTo(30);
            assertThat(r.getCustomRoleId()).isEqualTo(role.getCustomRoleId());
        });
        assertThatThrownBy(() -> ruleArea().plan(scope, edit(SettingEdit.UPDATE, "EXPORT_ALL", Map.of("maxDays", 3))))
                .isInstanceOf(SettingRefusal.class);
    }

    @Test
    void anExternalRuleAnOutOfRangeCapAndAnotherUniversesRulesAreRefusedByTheService() {
        Long universeId = universe();
        Long theirs = universe();
        String admin = universeAdmin(universeId);
        SettingScope scope = scope(admin, universeId);

        assertThat(((Map<?, ?>) ruleArea().read(scope)).get("externalAvailable")).isEqualTo(false);
        assertThatThrownBy(() -> ruleArea().apply(scope, edit(SettingEdit.UPDATE, "MASKING_RELEASE",
                Map.of("source", "EXTERNAL", "maxDays", 7)), Map.of()))
                .isInstanceOfSatisfying(ApprovalRefusalException.class,
                        e -> assertThat(e.getRefusal()).isEqualTo(ApprovalRefusal.EXTERNAL_UNAVAILABLE));
        assertThatThrownBy(() -> ruleArea().apply(scope, edit(SettingEdit.UPDATE, "MASKING_RELEASE",
                Map.of("source", "BUILT_IN", "approverKind", "UNIVERSE_ADMIN", "maxDays", 91)), Map.of()))
                .isInstanceOfSatisfying(ApprovalRefusalException.class,
                        e -> assertThat(e.getRefusal()).isEqualTo(ApprovalRefusal.DAYS_OUT_OF_RANGE));
        assertThatThrownBy(() -> ruleArea().read(scope(admin, theirs))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> ruleArea().apply(scope(admin, theirs), edit(SettingEdit.UPDATE, "MASKING_RELEASE",
                Map.of("source", "BUILT_IN", "approverKind", "UNIVERSE_ADMIN", "maxDays", 7)), Map.of()))
                .isInstanceOf(BusinessException.class);

        assertThat(rules.findByUniverseIdOrderByActionAsc(universeId)).isEmpty();
        assertThat(rules.findByUniverseIdOrderByActionAsc(theirs)).isEmpty();
    }

    @Test
    void deletingARuleThroughTheAreaLeavesTheActionWithNoRule() {
        Long universeId = universe();
        String admin = universeAdmin(universeId);
        SettingScope scope = scope(admin, universeId);
        ruleArea().apply(scope, edit(SettingEdit.UPDATE, "MASKING_RELEASE", Map.of("source", "BUILT_IN",
                "approverKind", "UNIVERSE_ADMIN", "maxDays", 7)), Map.of());

        ruleArea().apply(scope, edit(SettingEdit.DELETE, "MASKING_RELEASE", Map.of()), Map.of());

        assertThat(rules.findByUniverseIdOrderByActionAsc(universeId)).isEmpty();
        assertThatThrownBy(() -> ruleArea().plan(scope, edit(SettingEdit.DELETE, "MASKING_RELEASE", Map.of())))
                .isInstanceOf(SettingRefusal.class).hasMessageContaining("nothing to delete");
    }
}
