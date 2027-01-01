package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.guardrail.GuardrailService;
import com.daquv.quvi.service.issue.AnswerBranchService;
import com.daquv.quvi.service.issue.IssueService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: invariant — <b>답을 기다리는 신고는 그것에 답하는 사람(Issue 를 처리하는 역할)의 Inbox 점만 켠다.</b> Auditor 는
 * 신고에 답하지도 맡지도 않으므로, 기다리는 신고가 몇 건이든 그 사람의 수는 0 이다.
 *
 * Rule: ISS-C8
 */
class WaitingVocCountsOnlyForHandlersTest {

    private static final long WAITING = 3L;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        IssueService issueService = mock(IssueService.class);
        when(issueService.countOpenVoc(any())).thenReturn(WAITING);
        SettingService settingService = mock(SettingService.class);
        when(settingService.universeIdOf(any())).thenReturn(1L);
        IssueController controller = new IssueController(issueService, settingService,
                mock(AnswerBranchService.class), mock(UniverseScopeGuard.class), mock(GuardrailService.class));
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void everyHandlingRoleSeesTheWaitingVocs() throws Exception {
        for (QuviRole role : IssueService.HANDLERS) {
            signIn(role);
            mockMvc.perform(get("/issues/open-voc-count"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.count").value(WAITING));
        }
    }

    @Test
    void anAuditorIsNotLitByWaitingVocs() throws Exception {
        signIn(QuviRole.AUDITOR);
        mockMvc.perform(get("/issues/open-voc-count"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.count").value(0));
    }

    private static void signIn(QuviRole role) {
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser(), Set.of(role));
    }
}
