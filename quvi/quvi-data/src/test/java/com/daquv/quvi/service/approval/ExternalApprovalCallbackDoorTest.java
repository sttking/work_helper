package com.daquv.quvi.service.approval;

import com.daquv.quvi.controller.ExternalApprovalCallbackController;
import com.daquv.quvi.entity.ApprovalRequest;
import com.daquv.quvi.exception.ApprovalRefusal;
import com.daquv.quvi.exception.ApprovalRefusalException;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.util.StandardWebhooks;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: boundary — 바깥 승인 시스템이 HTTP 로 결정을 되부르는 문. 서명은 받은 본문의 바이트에 대한 것이라 본문은 다시 쓰이지 않고
 * 그대로 서명 확인에 닿고, 응답은 상태와 {@code {"code": …}} 하나뿐이다. 문은 인증 없이 열려 있고(보안 설정) POST 만 받는다.
 *
 * Rule: AP-C2
 */
class ExternalApprovalCallbackDoorTest {

    private static final String SECRET = "whsec_" + Base64.getEncoder().encodeToString(secretBytes());
    private static final String PATH = "/approval-callback/{requestId}";

    private final ApprovalRequestService requests = mock(ApprovalRequestService.class);
    private final List<ExternalDecision> taken = new ArrayList<>();
    private MockMvc http;

    private static byte[] secretBytes() {
        byte[] bytes = new byte[32];
        for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) (i * 3 + 2);
        return bytes;
    }

    @BeforeEach
    void setUp() {
        ExternalApprovalGateway enabled = new ExternalApprovalGateway() {
            @Override public boolean available() { return true; }
            @Override public Optional<String> forward(ApprovalRequest r, String reason, String n) {
                return Optional.empty();
            }
            @Override public ExternalDecision poll(ApprovalRequest r) { return ExternalDecision.none(); }
        };
        doAnswer(i -> {
            taken.add(i.getArgument(1));
            return null;
        }).when(requests).receiveExternal(eq(5L), any());
        ExternalApprovalCallback callback = new ExternalApprovalCallback(requests, enabled,
                new ApprovalAuditTrail(mock(AuditLogService.class)), SECRET, Clock.systemUTC());
        http = MockMvcBuilders.standaloneSetup(new ExternalApprovalCallbackController(callback)).build();
    }

    private MvcResult signedPost(long id, byte[] body, String webhookId) throws Exception {
        String stamp = String.valueOf(System.currentTimeMillis() / 1000);
        return http.perform(post(PATH, id).contentType(MediaType.APPLICATION_JSON).content(body)
                .header("webhook-id", webhookId).header("webhook-timestamp", stamp)
                .header("webhook-signature", StandardWebhooks.sign(SECRET, webhookId, stamp, body))).andReturn();
    }

    @Test
    void theBodyReachesTheSignatureCheckAsTheExactBytesThatWereSigned() throws Exception {
        // 공백·줄바꿈·비ASCII 가 든 본문 — 다시 쓰이면 서명이 맞지 않는다.
        byte[] body = "{ \"decision\" : \"APPROVED\",\n  \"approver\":\"결재 담당 / Lee\" , \"days\": 3 }".getBytes(StandardCharsets.UTF_8);

        MvcResult result = signedPost(5, body, "msg_exact");

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(result.getResponse().getContentAsString()).isEqualTo("{\"code\":\"OK\"}");
        assertThat(taken).singleElement().isEqualTo(
                new ExternalDecision(ExternalDecision.Outcome.APPROVED, "결재 담당 / Lee", 3, null));
    }

    @Test
    void aBodyRewrittenAfterSigningIsNotTaken() throws Exception {
        byte[] signed = "{\"decision\":\"APPROVED\",\"approver\":\"ext-boss\"}".getBytes(StandardCharsets.UTF_8);
        String stamp = String.valueOf(System.currentTimeMillis() / 1000);
        String signature = StandardWebhooks.sign(SECRET, "msg_re", stamp, signed);

        http.perform(post(PATH, 5).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\": \"APPROVED\", \"approver\": \"ext-boss\"}")
                        .header("webhook-id", "msg_re").header("webhook-timestamp", stamp).header("webhook-signature", signature))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string("{\"code\":\"BAD_SIGNATURE\"}"));
        assertThat(taken).isEmpty();
    }

    @Test
    void aRefusalLeavesAsItsStatusAndItsNameAndNothingMore() throws Exception {
        doAnswer(i -> {
            throw new ApprovalRefusalException(ApprovalRefusal.NOT_PENDING);
        }).when(requests).receiveExternal(eq(6L), any());

        MvcResult result = signedPost(6, "{\"decision\":\"APPROVED\",\"approver\":\"ext-boss\"}".getBytes(StandardCharsets.UTF_8),
                "msg_refused");

        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        assertThat(result.getResponse().getContentAsString()).isEqualTo("{\"code\":\"NOT_PENDING\"}");
    }

    @Test
    void aCallWithoutTheThreeSignatureHeadersIsRefusedAsUnsigned() throws Exception {
        http.perform(post(PATH, 5).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"APPROVED\",\"approver\":\"ext-boss\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string("{\"code\":\"BAD_SIGNATURE\"}"));
        assertThat(taken).isEmpty();
    }

    @Test
    void aBodyPastTheLimitIsRefusedWithoutBeingRead() throws Exception {
        byte[] huge = new byte[33 * 1024];

        http.perform(post(PATH, 5).contentType(MediaType.APPLICATION_JSON).content(huge))
                .andExpect(status().isPayloadTooLarge());
        assertThat(taken).isEmpty();
    }

    @Test
    void onlyPostIsAccepted() throws Exception {
        http.perform(get(PATH, 5)).andExpect(status().isMethodNotAllowed());
    }

    @Test
    void theSecurityConfigOpensTheDoorWithoutALoginSinceTheSignatureIsTheIdentity() throws Exception {
        String source = Files.readString(Path.of("src/main/java/com/daquv/quvi/config/security/SecurityConfig.java"));

        int door = source.indexOf("requestMatchers(HttpMethod.POST, ExternalApprovalCallbackController.PATH).permitAll()");
        int catchAll = source.indexOf(".anyRequest().authenticated()");

        assertThat(door).isGreaterThan(0).isLessThan(catchAll);
    }
}
