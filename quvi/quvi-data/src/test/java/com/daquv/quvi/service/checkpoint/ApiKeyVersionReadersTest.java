package com.daquv.quvi.service.checkpoint;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Resources Version 의 API Key 이력은 System Admin 과 Auditor 만 읽는다. API Key 는 System Admin 이
 * 운영하는 배포 전역 자격증명이라, Resources Version 을 여는 Universe Admin 에게는 목록·한 건·시점 보기 어디에서도 보이지 않는다.
 *
 * Rule: RV-C8
 */
class ApiKeyVersionReadersTest extends BaseIntegrationTest {

    @Autowired private CheckpointVersionService versions;
    @Autowired private UserRepository userRepository;

    private String key;
    private String entryId;

    @BeforeEach
    void recordApiKey() {
        actAs(UserFixtures.createUser("ak_master_" + suffix()), UserFixtures.DEPLOYMENT_ADMIN_ROLES);
        key = "apikey:" + suffix();
        versions.record(VersionItem.of(VersionItemKind.API_KEY, key, "partner-key"), null,
                Map.of("keyName", "partner-key", "status", "ACTIVE"));
        entryId = versions.latest(VersionChain.RESOURCES, key).orElseThrow().id();
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void Universe_Admin_에게는_목록_한_건_시점_어디에도_없다() {
        actAs(UserFixtures.createUser("ak_admin_" + suffix()), UserFixtures.OPERATOR_ROLES);

        assertThat(listed()).isFalse();
        assertThat(atNow()).isFalse();
        assertThatThrownBy(() -> versions.detail(VersionChain.RESOURCES, entryId))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void System_Admin_은_본다() {
        actAs(UserFixtures.createUser("ak_master2_" + suffix()), UserFixtures.DEPLOYMENT_ADMIN_ROLES);

        assertThat(listed()).isTrue();
        assertThat(atNow()).isTrue();
        assertThat(versions.detail(VersionChain.RESOURCES, entryId).entry().key()).isEqualTo(key);
    }

    @Test
    void Auditor_는_본다() {
        actAs(UserFixtures.createUser("ak_auditor_" + suffix()), Set.of(QuviRole.AUDITOR));

        assertThat(listed()).isTrue();
        assertThat(atNow()).isTrue();
        assertThat(versions.detail(VersionChain.RESOURCES, entryId).entry().key()).isEqualTo(key);
    }

    private boolean listed() {
        return versions.list(VersionChain.RESOURCES, null, 0, 200).items().stream()
                .anyMatch(v -> key.equals(v.entry().key()));
    }

    private boolean atNow() {
        return versions.stateAt(VersionChain.RESOURCES, Instant.now().plusSeconds(1), null).stream()
                .anyMatch(p -> key.equals(p.key()));
    }

    private void actAs(User user, Set<QuviRole> roles) {
        userRepository.save(user);
        QuviUserDetails details = new QuviUserDetails(user, roles);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
