package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.issue.IssueAnswerRequest;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.entity.GuardrailEvent;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.GuardrailEventRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService.Document;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService.Mode;
import com.daquv.quvi.service.guardrail.GuardrailRule;
import com.daquv.quvi.service.guardrail.GuardrailScope;
import com.daquv.quvi.service.guardrail.GuardrailService;
import com.daquv.quvi.service.issue.AnswerBranchService;
import com.daquv.quvi.service.issue.IssueService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: invariant — Issue 화면에서 질문에 적은 자유 답도 사람 입력이라, agent 가 그 답으로 도는 run 이 읽기 전에
 * {@code quviBot} 표면으로 Guardrail 을 지난다. Enforce 의 Block 은 답을 기록하지도 질문을 닫지도 않고 걸린 글 없이 규칙을
 * 말하며, Mask 는 가린 글을 답으로 기록해 run 이 그것을 읽게 한다.
 *
 * Rule: GR-I11
 */
// 탐지기의 정규식 벽시계 예산 때문에 GuardrailServiceTest 와 같이 혼자 돈다.
@Isolated
class QuestionAnswerPassesTheGuardrailTest {

    private static final String RRN = "900101-1234567";
    private static final String BODY = "{\"labels\":[\"STATUS_CD\"],\"text\":\"주민번호 " + RRN + " 고객은 해지 상태다\"}";

    private final GuardrailPolicyService policy = mock(GuardrailPolicyService.class);
    private final GuardrailScope scope = mock(GuardrailScope.class);
    private final GuardrailEventRepository events = mock(GuardrailEventRepository.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final IssueService issueService = mock(IssueService.class);
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        when(scope.universeOfActor(any())).thenReturn(null);
        when(issueService.answer(any(), anyLong(), any())).thenReturn(mock(IssueDto.class));
        SettingService settingService = mock(SettingService.class);
        when(settingService.universeIdOf(any())).thenReturn(1L);
        IssueController controller = new IssueController(issueService, settingService,
                mock(AnswerBranchService.class), mock(UniverseScopeGuard.class),
                new GuardrailService(policy, scope, events, audit, new ObjectMapper()));
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser(), Set.of(QuviRole.SL_EDITOR));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void policy(GuardrailRule.Action action) {
        GuardrailRule rule = new GuardrailRule(GuardrailRule.Direction.INBOUND, GuardrailRule.Detector.PII, action, true,
                List.of(), List.of(), null, null, List.of(), null, List.of());
        when(policy.current(null)).thenReturn(new Document(Mode.ENFORCE, Map.of("pii", rule)));
    }

    @Test
    void aBlockedFreeAnswerIsNotRecordedAndNamesTheRuleNotTheText() throws Exception {
        policy(GuardrailRule.Action.BLOCK);

        mockMvc.perform(post("/issues/1/answer").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("pii")))
                .andExpect(content().string(not(containsString("1234567"))));

        verify(issueService, never()).answer(any(), anyLong(), any());
        verify(audit).recordAs(anyString(), eq("tool." + GuardrailService.INPUT_TOOL), any(), eq(false), anyString(),
                any());
        ArgumentCaptor<GuardrailEvent> saved = ArgumentCaptor.forClass(GuardrailEvent.class);
        verify(events).save(saved.capture());
        assertThat(saved.getValue().getSurface()).isEqualTo("quviBot");
        assertThat(saved.getValue().getTool()).isEqualTo(GuardrailService.INPUT_TOOL);
    }

    @Test
    void aMaskedFreeAnswerIsRecordedMasked() throws Exception {
        policy(GuardrailRule.Action.MASK);

        mockMvc.perform(post("/issues/1/answer").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk());

        ArgumentCaptor<IssueAnswerRequest> recorded = ArgumentCaptor.forClass(IssueAnswerRequest.class);
        verify(issueService).answer(any(), eq(1L), recorded.capture());
        assertThat(recorded.getValue().text()).contains("[masked:RRN]").doesNotContain("1234567");
        assertThat(recorded.getValue().labels()).containsExactly("STATUS_CD");
    }
}
