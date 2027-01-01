package com.daquv.quvi.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.util.EnumSet;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.starterquestion.StarterQuestionAuthoringViewService;
import com.daquv.quvi.service.starterquestion.StarterQuestionService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;

/**
 * Purpose: invariant — Starter Question 을 쓰는 화면의 읽기(판·Gold 후보)는 Universe 의 일을 하고 읽는 사람의 것이다. /universes/**
 * 의 넓은 읽기 문은 Universe 목록 화면들을 위한 것이라, 그 문으로 Access Admin 이 범위의 고른 고객 질문을 읽지 않는다 — 역할을 주는
 * 사람은 그 일을 하는 사람과 갈린다.
 *
 * Rule: AR-C6
 */
class StarterQuestionAuthoringReadIsForCuratorsTest {

    private final StarterQuestionAuthoringController controller = new StarterQuestionAuthoringController(
            mock(StarterQuestionService.class), mock(StarterQuestionAuthoringViewService.class),
            mock(UniverseScopeGuard.class));

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anAccessAdminCannotReadTheAuthoringBoardOrItsCandidates() {
        UserFixtures.setAuthentication(UserFixtures.createUser("aa"), EnumSet.of(QuviRole.ACCESS_ADMIN));

        assertThatThrownBy(() -> controller.board(1L)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> controller.goldCases(1L, null, null)).isInstanceOf(BusinessException.class);
    }

    @Test
    void curatorsReadThem() {
        for (QuviRole role : QuviRole.CURATION_READERS) {
            UserFixtures.setAuthentication(UserFixtures.createUser("c-" + role), EnumSet.of(role));

            assertThat(controller.board(1L).getStatusCode().is2xxSuccessful()).as("%s", role).isTrue();
            assertThat(controller.goldCases(1L, null, null).getStatusCode().is2xxSuccessful()).as("%s", role).isTrue();
        }
    }
}
