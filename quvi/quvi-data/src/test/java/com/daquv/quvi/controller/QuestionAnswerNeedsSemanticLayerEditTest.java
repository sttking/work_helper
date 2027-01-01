package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.issue.IssueDto;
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
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: invariant — <b>질문에는 Semantic Layer 를 고칠 수 있는 사람(어느 단계든)만 답한다.</b> Universe Admin·System Admin
 * 이나 Auditor 의 답은 아무것도 기록하기 전에 거절돼 질문이 열려 있다 — agent 가 답한 사람으로 고치므로, 받으면 아무것도
 * 쓰지 못한 채 질문만 닫힌다.
 *
 * Rule: ISS-I10
 */
class QuestionAnswerNeedsSemanticLayerEditTest {

    private static final String BODY = "{\"labels\":[\"STATUS_CD\"]}";

    private MockMvc mockMvc;
    private IssueService issueService;

    @BeforeEach
    void setUp() {
        issueService = mock(IssueService.class);
        when(issueService.answer(any(), anyLong(), any())).thenReturn(mock(IssueDto.class));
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
    void everySemanticLayerLevelAnswers() throws Exception {
        for (QuviRole level : QuviRole.SL_LADDER) {
            signIn(level);
            mockMvc.perform(post("/issues/1/answer").contentType(MediaType.APPLICATION_JSON).content(BODY))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void anAdministrativeRoleWithoutALevelIsRejectedBeforeAnythingIsRecorded() throws Exception {
        for (QuviRole role : List.of(QuviRole.UNIVERSE_ADMIN, QuviRole.SYSTEM_ADMIN, QuviRole.AUDITOR)) {
            signIn(role);
            mockMvc.perform(post("/issues/1/answer").contentType(MediaType.APPLICATION_JSON).content(BODY))
                    .andExpect(status().isForbidden());
        }
        verify(issueService, never()).answer(any(), anyLong(), any());
    }

    private static void signIn(QuviRole role) {
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser(), Set.of(role));
    }
}
