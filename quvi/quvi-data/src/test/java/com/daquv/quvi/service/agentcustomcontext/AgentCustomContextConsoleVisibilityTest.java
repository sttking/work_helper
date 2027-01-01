package com.daquv.quvi.service.agentcustomcontext;


import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.fixture.UserFixtures;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.repository.AgentCustomContextRepository;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 콘솔 agent 와 설정 화면의 목록에는 universe 소유만 나온다. 누구의 개인 항목도, 부른 사람 자신의 것도
 * 나오지 않는다 — 이 목록이 곧 편집 가능 범위이고 개인 항목은 quring 만 쓴다.
 *
 * Rule: ACC-A9, ACC-I17
 */
class AgentCustomContextConsoleVisibilityTest extends BaseIntegrationTest {

    @Autowired private AgentCustomContextService service;
    @Autowired private AgentCustomContextRepository repository;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void nobodysPersonalItemIsListed_notEvenTheCallers() {
        String me = UserFixtures.createAdminUser().getUserId();
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        long version = 990_061L;
        save(AgentCustomContextOwnerType.USER, me, null, "내 표기");
        save(AgentCustomContextOwnerType.USER, "someone-else", null, "남의 표기");
        save(AgentCustomContextOwnerType.UNIVERSE, AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY, version, "분석 모드");

        assertThat(service.list(version)).extracting(AgentCustomContext::getTitle).containsExactly("분석 모드");
    }

    private void save(AgentCustomContextOwnerType ownerType, String ownerKey, Long version, String title) {
        repository.saveAndFlush(AgentCustomContext.builder().versionId(version).ownerType(ownerType).ownerKey(ownerKey)
                .kind(AgentCustomContextKind.MEMORY).title(title).status(AgentCustomContextStatus.ACTIVE)
                .priority(0).build());
    }
}
