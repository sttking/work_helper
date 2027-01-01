package com.daquv.quvi.service.guardrail;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.checkpoint.CheckpointRestoreService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.EntryView;
import com.daquv.quvi.service.checkpoint.VersionChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Guardrail 규칙을 고치면 규칙마다 Resources Version 항목이 쌓이고, 한 규칙을 되돌려도 다른 규칙과 모드는
 * 움직이지 않는다. 모드 전환도 자기 항목이다. 아무 규칙도 없는 문서는 Monitor 다. 해체 중이거나 이미 없는 Universe 의 규칙·모드는
 * System Admin 이라도 되돌려 다시 쓰지 못한다. 결과 쪽 크기 규칙을 Mask 로 기록한 옛 항목은 거절되지 않고 Flag 로 되살아난다.
 * Universe 층의 규칙·모드는 평소 고치기처럼 그 Universe 에 선 사람만 되돌린다 — System Admin 이라도 다른 Universe 에 서서는 못 한다.
 *
 * Rule: GR-I6, RV-I5, RV-C2
 */
class GuardrailVersionTest extends BaseIntegrationTest {

    @Autowired private GuardrailPolicyService policy;
    @Autowired private CheckpointVersionService versions;
    @Autowired private CheckpointRestoreService restoreService;
    @Autowired private UserRepository userRepository;
    @Autowired private UniverseRepository universeRepository;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);
    private final String ruleA = "gr-a-" + suffix;
    private final String ruleB = "gr-b-" + suffix;
    private Long universeId;
    private User master;

    // Universe 층은 선 Universe 의 것만 쓴다 — System Admin 도 그 Universe 에 서야 그 층을 되돌린다.
    @BeforeEach
    void actAsMaster() {
        universeId = universeRepository.save(Universe.builder().name("gr_universe_" + suffix).build()).getUniverseId();
        master = UserFixtures.createUser("gr_master_" + suffix);
        master.assignUniverse(universeId);
        userRepository.save(master);
        UserFixtures.setAuthentication(master, UserFixtures.DEPLOYMENT_ADMIN_ROLES);
    }

    // DB 는 rollback 되지만 bean 이 들고 있는 정책은 남는다 — 다음 test 가 보지 않게 걷는다.
    @AfterEach
    void clear() {
        policy.remove(null, ruleA);
        policy.remove(universeId, ruleA);
        policy.setMode(universeId, GuardrailPolicyService.Mode.MONITOR);
        policy.remove(null, ruleB);
        policy.setMode(null, GuardrailPolicyService.Mode.MONITOR);
        SecurityContextHolder.clearContext();
    }

    private static GuardrailRule rule(GuardrailRule.Action action) {
        return new GuardrailRule(GuardrailRule.Direction.INBOUND, GuardrailRule.Detector.PII, action, true,
                List.of(), List.of(), null, null, List.of(), null, List.of());
    }

    private List<EntryView> entries(String key) {
        return versions.list(VersionChain.RESOURCES, null, 0, 200).items().stream()
                .filter(e -> e.entry().key().equals(key)).toList();
    }

    @Test
    void ruleEditsAreRecordedPerRule_andRestoringOneLeavesTheOthers() {
        policy.put(null, ruleA, rule(GuardrailRule.Action.FLAG));
        policy.put(null, ruleB, rule(GuardrailRule.Action.FLAG));
        policy.put(null, ruleA, rule(GuardrailRule.Action.BLOCK));

        List<EntryView> rowsA = entries("guardrail:" + ruleA);
        assertThat(rowsA).hasSizeGreaterThanOrEqualTo(2);
        assertThat(entries("guardrail:" + ruleB)).isNotEmpty();

        EntryView firstA = rowsA.get(rowsA.size() - 1);
        restoreService.restore(VersionChain.RESOURCES, firstA.entry().id());

        GuardrailPolicyService.Document doc = policy.read(null);
        assertThat(doc.rules().get(ruleA).action()).isEqualTo(GuardrailRule.Action.FLAG);
        assertThat(doc.rules().get(ruleB).action()).isEqualTo(GuardrailRule.Action.FLAG);
    }

    @Test
    void anOutboundSizeMaskEntryFromBeforeTheRefusalRestoresAsFlag() {
        Map<String, Object> older = new HashMap<>();
        older.put("direction", "OUTBOUND");
        older.put("detector", "SIZE");
        older.put("action", "MASK");
        older.put("enabled", true);
        older.put("limit", 4000);

        policy.restoreRule(null, ruleA, older);

        GuardrailRule restored = policy.read(null).rules().get(ruleA);
        assertThat(restored.action()).isEqualTo(GuardrailRule.Action.FLAG);
        assertThat(restored.limit()).isEqualTo(4000);
    }

    @Test
    void modeSwitchIsItsOwnItem_andDefaultsToMonitor() {
        assertThat(policy.read(null).mode()).isEqualTo(GuardrailPolicyService.Mode.MONITOR);

        policy.setMode(null, GuardrailPolicyService.Mode.ENFORCE);

        assertThat(entries("guardrail-mode")).isNotEmpty();
        assertThat(policy.read(null).mode()).isEqualTo(GuardrailPolicyService.Mode.ENFORCE);
    }

    @Test
    void aUniverseLayerKeepsItsOwnItems_andRestoringOneReachesThatLayerOnly() {
        policy.put(null, ruleA, rule(GuardrailRule.Action.FLAG));
        policy.put(universeId, ruleA, rule(GuardrailRule.Action.FLAG));
        policy.put(universeId, ruleA, rule(GuardrailRule.Action.BLOCK));

        List<EntryView> rows = entries("guardrail:" + universeId + ":" + ruleA);
        assertThat(rows).hasSizeGreaterThanOrEqualTo(2);
        restoreService.restore(VersionChain.RESOURCES, rows.get(rows.size() - 1).entry().id());

        assertThat(policy.read(universeId).rules().get(ruleA).action()).isEqualTo(GuardrailRule.Action.FLAG);
        assertThat(policy.read(null).rules().get(ruleA).action()).isEqualTo(GuardrailRule.Action.FLAG);
        assertThat(GuardrailPolicyService.scopeOfKey("guardrail:" + universeId + ":" + ruleA)).isEqualTo(universeId);
        assertThat(GuardrailPolicyService.scopeOfKey("guardrail:" + ruleA)).isNull();
        assertThat(GuardrailPolicyService.scopeOfKey("guardrail-mode:" + universeId)).isEqualTo(universeId);
        assertThat(GuardrailPolicyService.scopeOfKey("guardrail-mode")).isNull();
    }

    @Test
    void dissolvingAUniverseClosesItsGuardrailItems_andTheirRevertIsRefused() {
        policy.put(universeId, ruleA, rule(GuardrailRule.Action.FLAG));
        policy.put(universeId, ruleA, rule(GuardrailRule.Action.BLOCK));
        policy.setMode(universeId, GuardrailPolicyService.Mode.ENFORCE);
        String ruleKey = "guardrail:" + universeId + ":" + ruleA;

        versions.closeUniverse(universeId);

        List<EntryView> rows = entries(ruleKey);
        assertThat(rows.get(0).entry().after()).isNull();
        assertThat(entries("guardrail-mode:" + universeId).get(0).entry().after()).isNull();
        EntryView earlier = rows.get(rows.size() - 1);
        assertThat(earlier.restorable()).isFalse();
        assertThatThrownBy(() -> restoreService.restore(VersionChain.RESOURCES, earlier.entry().id()))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void aDissolvingUniverseRefusesTheRevertOfItsRulesAndMode() {
        policy.put(universeId, ruleA, rule(GuardrailRule.Action.FLAG));
        policy.put(universeId, ruleA, rule(GuardrailRule.Action.BLOCK));
        policy.setMode(universeId, GuardrailPolicyService.Mode.ENFORCE);
        policy.setMode(universeId, GuardrailPolicyService.Mode.MONITOR);
        List<EntryView> rules = entries("guardrail:" + universeId + ":" + ruleA);
        List<EntryView> modes = entries("guardrail-mode:" + universeId);

        // 해체의 첫 걸음만 지난 자리 — 아직 항목의 삭제 기록이 없어 기록만으로는 되돌릴 수 있어 보인다.
        Universe universe = universeRepository.findById(universeId).orElseThrow();
        universe.markDeleting();
        universeRepository.saveAndFlush(universe);

        assertThat(rules.get(rules.size() - 1).restorable()).isTrue();
        assertThatThrownBy(() -> restoreService.restore(VersionChain.RESOURCES, rules.get(rules.size() - 1).entry().id()))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> restoreService.restore(VersionChain.RESOURCES, modes.get(modes.size() - 1).entry().id()))
                .isInstanceOf(BusinessException.class);
        assertThat(policy.read(universeId).rules().get(ruleA).action()).isEqualTo(GuardrailRule.Action.BLOCK);
        assertThat(policy.read(universeId).mode()).isEqualTo(GuardrailPolicyService.Mode.MONITOR);
    }

    @Test
    void aUniverseThatIsGoneRefusesTheRevertOfItsRules() {
        policy.put(universeId, ruleA, rule(GuardrailRule.Action.FLAG));
        policy.put(universeId, ruleA, rule(GuardrailRule.Action.BLOCK));
        List<EntryView> rules = entries("guardrail:" + universeId + ":" + ruleA);

        universeRepository.deleteById(universeId);
        universeRepository.flush();

        assertThatThrownBy(() -> restoreService.restore(VersionChain.RESOURCES, rules.get(rules.size() - 1).entry().id()))
                .isInstanceOf(BusinessException.class);
        assertThat(policy.read(universeId).rules().get(ruleA).action()).isEqualTo(GuardrailRule.Action.BLOCK);
    }

    @Test
    void aSystemAdminStandingInAnotherUniverseCannotRevertThatUniversesRulesOrMode() {
        policy.put(universeId, ruleA, rule(GuardrailRule.Action.FLAG));
        policy.put(universeId, ruleA, rule(GuardrailRule.Action.BLOCK));
        policy.setMode(universeId, GuardrailPolicyService.Mode.ENFORCE);
        policy.setMode(universeId, GuardrailPolicyService.Mode.MONITOR);
        policy.put(null, ruleB, rule(GuardrailRule.Action.FLAG));
        policy.put(null, ruleB, rule(GuardrailRule.Action.BLOCK));
        List<EntryView> rules = entries("guardrail:" + universeId + ":" + ruleA);
        List<EntryView> modes = entries("guardrail-mode:" + universeId);
        List<EntryView> deploymentRules = entries("guardrail:" + ruleB);

        Long other = universeRepository.save(Universe.builder().name("gr_other_" + suffix).build()).getUniverseId();
        master.assignUniverse(other);
        userRepository.saveAndFlush(master);

        assertThatThrownBy(() -> restoreService.restore(VersionChain.RESOURCES, rules.get(rules.size() - 1).entry().id()))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> restoreService.restore(VersionChain.RESOURCES, modes.get(modes.size() - 1).entry().id()))
                .isInstanceOf(BusinessException.class);
        assertThat(policy.read(universeId).rules().get(ruleA).action()).isEqualTo(GuardrailRule.Action.BLOCK);
        assertThat(policy.read(universeId).mode()).isEqualTo(GuardrailPolicyService.Mode.MONITOR);

        restoreService.restore(VersionChain.RESOURCES, deploymentRules.get(deploymentRules.size() - 1).entry().id());
        assertThat(policy.read(null).rules().get(ruleB).action()).isEqualTo(GuardrailRule.Action.FLAG);
    }
}
