package com.daquv.quvi.service.checkpoint;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseAssignmentService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 배포 전체를 보지 않는 사람에게 Universe 하나의 항목 이력은 자기가 선 Universe 의 것만 보인다. 배정이 빈
 * 사람은 배포 기본 Universe 에 서므로, 그 Universe 의 Assignment Condition 을 고칠 수 있는 사람은 그 이력도 목록·한 건·시점
 * 보기에서 보고, 남의 Universe 의 이력은 어디에서도 보지 못한다.
 *
 * Rule: RV-C8
 */
class UniverseItemVersionReadersTest extends BaseIntegrationTest {

    @Autowired private CheckpointVersionService versions;
    @Autowired private UniverseAssignmentService assignmentService;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private SettingService settingService;

    private Long deploymentDefault;
    private Long other;
    private Object defaultBefore;

    @BeforeEach
    void setUp() {
        deploymentDefault = universeRepository.save(Universe.builder().name("rv-default-" + suffix()).build())
                .getUniverseId();
        other = universeRepository.save(Universe.builder().name("rv-other-" + suffix()).build()).getUniverseId();
        defaultBefore = ReflectionTestUtils.getField(settingService, "defaultUniverseId");
        ReflectionTestUtils.setField(settingService, "defaultUniverseId", deploymentDefault);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        ReflectionTestUtils.setField(settingService, "defaultUniverseId", defaultBefore);
    }

    @Test
    void 배정_없이_기본_Universe_에_선_Universe_Admin_은_자기가_고친_조건의_이력을_본다() {
        actAs(UserFixtures.createUser("rv_unassigned_" + suffix()));
        assignmentService.save(deploymentDefault, "{{rvDept}} IN ('" + suffix() + "')");
        String key = "assignment:" + deploymentDefault;
        String entryId = versions.latest(VersionChain.RESOURCES, key).orElseThrow().id();

        assertThat(listed(key)).isTrue();
        assertThat(atNow(key)).isTrue();
        assertThat(versions.detail(VersionChain.RESOURCES, entryId).entry().key()).isEqualTo(key);
    }

    @Test
    void 남의_Universe_의_이력은_목록_한_건_시점_어디에도_없다() {
        User master = userRepository.save(UserFixtures.createUser("rv_master_" + suffix()));
        UserFixtures.setAuthentication(master, UserFixtures.DEPLOYMENT_ADMIN_ROLES);
        String key = "assignment:" + other;
        versions.record(VersionItem.of(VersionItemKind.UNIVERSE_ASSIGNMENT, key, "rv-other", other), null,
                Map.of("condition", "{{rvDept}} IN ('" + suffix() + "')"));
        String entryId = versions.latest(VersionChain.RESOURCES, key).orElseThrow().id();

        actAs(UserFixtures.createUser("rv_unassigned2_" + suffix()));

        assertThat(listed(key)).isFalse();
        assertThat(atNow(key)).isFalse();
        assertThatThrownBy(() -> versions.detail(VersionChain.RESOURCES, entryId))
                .isInstanceOf(BusinessException.class);
    }

    private boolean listed(String key) {
        return versions.list(VersionChain.RESOURCES, null, 0, 200).items().stream()
                .anyMatch(v -> key.equals(v.entry().key()));
    }

    private boolean atNow(String key) {
        return versions.stateAt(VersionChain.RESOURCES, Instant.now().plusSeconds(1), null).stream()
                .anyMatch(p -> key.equals(p.key()));
    }

    private void actAs(User unassigned) {
        userRepository.save(unassigned);
        UserFixtures.setAuthentication(unassigned, UserFixtures.OPERATOR_ROLES);
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
