package com.daquv.quvi.service.audit;

import com.daquv.quvi.config.filter.AuditLogFilter;
import com.daquv.quvi.service.sql.write.WriteAuditLine;
import com.daquv.quvi.service.sql.write.WriteTrail;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 요청 요약에 실리는 비밀값은 값 대신 표식으로 남는다.
 *
 * <p>잠그는 주장: Audit Log은 조회 권한이 넓고 오래 남는다 — 비밀값을 그대로 담으면 그 표가 곧
 * 비밀 저장소가 된다. 판정은 <b>이름만</b> 본다: 값의 모양으로 맞히려 들면 못 맞힌 것이 그대로 남는다.
 *
 * Rule: AU-I7
 */
class AuditLogSecretMaskingTest {

    @Test
    void 이름이_비밀을_가리키면_값이_안_남는다() {
        assertThat(AuditLogService.maskIfSecret("password", "hunter2")).isEqualTo(AuditLogService.MASKED);
        assertThat(AuditLogService.maskIfSecret("apiKey", "sk-1234")).isEqualTo(AuditLogService.MASKED);
        assertThat(AuditLogService.maskIfSecret("api_key", "sk-1234")).isEqualTo(AuditLogService.MASKED);
        assertThat(AuditLogService.maskIfSecret("X-Secret-Token", "abc")).isEqualTo(AuditLogService.MASKED);
        assertThat(AuditLogService.maskIfSecret("userPwd", "abc")).isEqualTo(AuditLogService.MASKED);
        assertThat(AuditLogService.maskIfSecret("dbUserPw", "abc")).isEqualTo(AuditLogService.MASKED);
        assertThat(AuditLogService.maskIfSecret("newPw", "abc")).isEqualTo(AuditLogService.MASKED);
        assertThat(AuditLogService.maskIfSecret("signupCode", "JOIN-7Q2X")).isEqualTo(AuditLogService.MASKED);
        assertThat(AuditLogService.maskIfSecret("code", "AUTH-C0DE")).isEqualTo(AuditLogService.MASKED);
        assertThat(AuditLogService.maskIfSecret("code_verifier", "V3R1F13R")).isEqualTo(AuditLogService.MASKED);
        assertThat(AuditLogService.maskIfSecret("accessToken", "eyJ.a")).isEqualTo(AuditLogService.MASKED);
        assertThat(AuditLogService.maskIfSecret("challengeToken", "ch-1")).isEqualTo(AuditLogService.MASKED);
        assertThat(AuditLogService.maskIfSecret("subject_token", "eyJ.s")).isEqualTo(AuditLogService.MASKED);
        assertThat(AuditLogService.maskIfSecret("otp", "123456")).isEqualTo(AuditLogService.MASKED);
        assertThat(AuditLogService.maskIfSecret("totp", "123456")).isEqualTo(AuditLogService.MASKED);
        assertThat(AuditLogService.maskIfSecret("sourceKey", "pk-live-1")).isEqualTo(AuditLogService.MASKED);
    }

    /** Pipelines 화면의 저장 본문과 Pipelines 편집 tool 의 인자 — 둘 다 원천 key 를 sourceKey 로 싣는다. */
    @Test
    void Pipeline_원천_key는_저장_본문에도_tool_인자에도_안_남는다() throws Exception {
        String summary = summaryOfJsonBody("{\"name\":\"orders\",\"sourceKind\":\"HTTP\","
                + "\"definition\":{\"http\":{\"keyIn\":\"HEADER\",\"keyName\":\"X-Key\"}},"
                + "\"sourceKey\":\"pk-live-1\",\"sourceKeySet\":true}");

        assertThat(summary).doesNotContain("pk-live-1")
                .contains("\"sourceKey\":\"" + AuditLogService.MASKED + "\"")
                .contains("\"sourceKeySet\":true").contains("\"keyIn\":\"HEADER\"");
        assertThat(AuditLogService.maskArgument("values", Map.of("name", "orders", "sourceKey", "pk-live-1")))
                .doesNotContain("pk-live-1").contains("name=orders");
    }

    /** Guardrail 시험 문장은 화면에서 안 남듯 agent 의 op test 인자(values.testSentence)로 와도 안 남는다. */
    @Test
    void Guardrail_시험_문장은_tool_인자에도_안_남는다() {
        String summary = AuditLogService.maskArgument("values",
                Map.of("direction", "INBOUND", "testSentence", "주민번호 900101-1234567 확인"));

        assertThat(summary).doesNotContain("900101-1234567").contains("direction=INBOUND")
                .contains("testSentence=" + AuditLogService.MASKED);
    }

    /** tool 호출 인자는 안쪽 이름까지 본다 — 공통 입구가 JSON 본문의 안쪽 이름을 가리는 것과 같은 판정이다. */
    @Test
    void tool_인자의_안쪽_비밀도_안_남는다() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("url", "https://mcp.example");
        config.put("headers", Map.of("apiKey", "sk-1234"));
        config.put("servers", List.of(Map.of("name", "a", "password", "hunter2")));

        String shown = AuditLogService.maskArgument("config", config);

        assertThat(shown).doesNotContain("sk-1234").doesNotContain("hunter2")
                .contains("https://mcp.example").contains("name=a");
        assertThat(AuditLogService.maskArgument("password", "hunter2")).isEqualTo(AuditLogService.MASKED);
        assertThat(AuditLogService.maskArgument("token", Map.of("a", "b"))).isEqualTo(AuditLogService.MASKED);
        assertThat(AuditLogService.maskArgument("limit", 10)).isEqualTo("10");
    }

    @Test
    void 공통_입구가_남기는_본문에도_DB_Source_비밀번호가_안_남는다() throws Exception {
        AuditLogService auditLogService = mock(AuditLogService.class);
        AuditTargetNamer targetNamer = mock(AuditTargetNamer.class);
        when(targetNamer.nameOf(anyString(), any())).thenReturn(Optional.empty());
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/db-connections");
        request.setContentType("application/json");
        request.setContent("{\"label\":\"core\",\"dbUserId\":\"app\",\"dbUserPw\":\"S3cret!\"}"
                .getBytes(StandardCharsets.UTF_8));

        // 핸들러가 본문을 읽어야 요약에 실린다 — 읽는 자리를 흉내 낸다.
        new AuditLogFilter(auditLogService, targetNamer, mock(ConversationReadTargets.class)).doFilter(request, new MockHttpServletResponse(),
                (req, res) -> req.getInputStream().readAllBytes());

        ArgumentCaptor<String> summary = ArgumentCaptor.forClass(String.class);
        verify(auditLogService).record(anyString(), anyString(), anyBoolean(), isNull(), summary.capture());
        assertThat(summary.getValue())
                .doesNotContain("S3cret!")
                .contains("\"dbUserPw\":\"" + AuditLogService.MASKED + "\"")
                .contains("\"dbUserId\":\"app\"");
    }

    @Test
    void form_본문으로_온_OAuth_비밀과_토큰도_안_남는다() throws Exception {
        AuditLogService auditLogService = mock(AuditLogService.class);
        AuditTargetNamer targetNamer = mock(AuditTargetNamer.class);
        when(targetNamer.nameOf(anyString(), any())).thenReturn(Optional.empty());
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/oauth/token");
        request.setContentType("application/x-www-form-urlencoded");
        String form = "grant_type=authorization_code&client_id=front&client_secret=Sh-h&refresh_token=eyJ.r"
                + "&code=AUTH-C0DE&code_verifier=V3R1F13R";
        request.setContent(form.getBytes(StandardCharsets.UTF_8));
        for (String pair : form.split("&")) {
            String[] kv = pair.split("=", 2);
            request.addParameter(kv[0], kv[1]);
        }

        // 핸들러가 파라미터를 읽는 순간 wrapper 가 form 원문을 캐시에 되쓴다 — 그 자리를 흉내 낸다.
        new AuditLogFilter(auditLogService, targetNamer, mock(ConversationReadTargets.class)).doFilter(request,
                new MockHttpServletResponse(), (req, res) -> req.getParameterMap());

        ArgumentCaptor<String> summary = ArgumentCaptor.forClass(String.class);
        verify(auditLogService).record(anyString(), anyString(), anyBoolean(), isNull(), summary.capture());
        assertThat(summary.getValue())
                .doesNotContain("Sh-h").doesNotContain("eyJ.r").doesNotContain("AUTH-C0DE").doesNotContain("V3R1F13R")
                .contains("client_id=front");
    }

    @Test
    void 본문_상한에서_잘려_닫는_따옴표가_없는_비밀값도_안_남는다() throws Exception {
        String filler = "x".repeat(8192 - "{\"note\":\"".length() - "\",\"password\":\"hunt".length());
        String body = "{\"note\":\"" + filler + "\",\"password\":\"hunter2-is-long\",\"after\":1}";
        int cut = body.indexOf("hunt") + 4;
        assertThat(body.getBytes(StandardCharsets.UTF_8)[cut - 1]).isEqualTo((byte) 't');

        String summary = summaryOfJsonBody(body);

        assertThat(summary).doesNotContain("hunt").contains("\"password\":\"" + AuditLogService.MASKED + "\"");
    }

    @Test
    void 문자열이_아닌_비밀값도_안_남는다() throws Exception {
        String summary = summaryOfJsonBody("{\"otp\": 123456, \"token\":true,\"limit\":10,\"label\":\"core\"}");

        assertThat(summary)
                .doesNotContain("123456").doesNotContain("true")
                .contains("\"otp\": \"" + AuditLogService.MASKED + "\"")
                .contains("\"token\":\"" + AuditLogService.MASKED + "\"")
                .contains("\"limit\":10").contains("\"label\":\"core\"");
    }

    @Test
    void 비밀_이름의_값이_객체나_목록이어도_통째로_안_남는다() throws Exception {
        String summary = summaryOfJsonBody("{\"credentials\":{\"user\":\"a\",\"key\":\"bbbb\"},"
                + "\"secret\":[\"s1\",{\"x\":\"]\\\"}\"}],\"password\":{\"v\":\"x\"},\"label\":\"core\","
                + "\"opts\":{\"apiKey\":\"k-1\",\"limit\":10}}");

        assertThat(summary)
                .doesNotContain("bbbb").doesNotContain("s1").doesNotContain("\"v\"").doesNotContain("k-1")
                .contains("\"credentials\":\"" + AuditLogService.MASKED + "\"")
                .contains("\"secret\":\"" + AuditLogService.MASKED + "\"")
                .contains("\"password\":\"" + AuditLogService.MASKED + "\"")
                .contains("\"label\":\"core\"").contains("\"limit\":10");
    }

    @Test
    void 본문_상한에서_잘려_닫히지_않은_비밀_객체도_안_남는다() throws Exception {
        String summary = summaryOfJsonBody("{\"label\":\"core\",\"credentials\":{\"user\":\"a\",\"key\":\"bb");

        assertThat(summary).doesNotContain("bb").contains("\"credentials\":\"" + AuditLogService.MASKED + "\"");
    }

    /** Webhook 헤더는 이름·값 짝이라 값의 이름("value")만 봐서는 비밀인 줄 모른다 — 거절된 저장·시험 발송도 본문째 남는다. */
    @Test
    void 자격증명_헤더_짝의_값은_비밀로_표시하지_않았어도_안_남는다() throws Exception {
        String summary = summaryOfJsonBody("{\"webhook\":{\"name\":\"hook\",\"headers\":["
                + "{\"name\":\"Authorization\",\"value\":\"Bearer sk-live-1\",\"secret\":false},"
                + "{\"value\":\"sid=c00k1e\",\"name\":\"cookie\",\"secret\":false},"
                + "{\"name\":\"X-Api-Key\",\"value\":\"k-9\",\"secret\":false},"
                + "{\"name\":\"X-Trace\",\"value\":\"t-1\",\"secret\":false}],"
                + "\"value\":\"kept\"},\"id\":null}");

        assertThat(summary)
                .doesNotContain("sk-live-1").doesNotContain("c00k1e").doesNotContain("k-9")
                .contains("\"name\":\"Authorization\",\"value\":\"" + AuditLogService.MASKED + "\"")
                .contains("\"value\":\"t-1\"").contains("\"value\":\"kept\"").contains("\"name\":\"hook\"");
    }

    @Test
    void tool_인자의_자격증명_헤더_짝도_값이_안_남는다() {
        Map<String, Object> authorization = new LinkedHashMap<>();
        authorization.put("name", "Proxy-Authorization");
        authorization.put("value", "Basic dXNlcjpwdw==");
        authorization.put("secret", false);

        String shown = AuditLogService.maskArgument("headers",
                List.of(authorization, Map.of("name", "X-Trace", "value", "t-1")));

        assertThat(shown).doesNotContain("dXNlcjpwdw==").contains("value=" + AuditLogService.MASKED)
                .contains("t-1");
    }

    /** Pipeline 의 HTTP 원천은 헤더를 이름→값 map 으로 싣는다 — 짝으로 적은 헤더와 같은 비밀이다. */
    @Test
    void 이름이_곧_key인_자격증명_헤더도_본문과_tool_인자에_안_남는다() throws Exception {
        String summary = summaryOfJsonBody("{\"name\":\"orders\",\"definition\":{\"http\":{\"headers\":{"
                + "\"Authorization\":\"Bearer sk-live-1\",\"Proxy-Authorization\":\"Basic dXNlcg==\","
                + "\"Cookie\":\"sid=c00k1e\",\"X-Trace\":\"t-1\"}}}}");

        assertThat(summary)
                .doesNotContain("sk-live-1").doesNotContain("dXNlcg==").doesNotContain("c00k1e")
                .contains("\"Authorization\":\"" + AuditLogService.MASKED + "\"")
                .contains("\"X-Trace\":\"t-1\"");

        String shown = AuditLogService.maskArgument("values", Map.of("http", Map.of("headers",
                Map.of("Authorization", "Bearer sk-live-1", "Proxy-Authorization", "Basic dXNlcg==",
                        "Cookie", "sid=c00k1e", "X-Trace", "t-1"))));

        assertThat(shown)
                .doesNotContain("sk-live-1").doesNotContain("dXNlcg==").doesNotContain("c00k1e")
                .contains("Authorization=" + AuditLogService.MASKED).contains("X-Trace=t-1");
    }

    private static String summaryOfJsonBody(String json) throws Exception {
        AuditLogService auditLogService = mock(AuditLogService.class);
        AuditTargetNamer targetNamer = mock(AuditTargetNamer.class);
        when(targetNamer.nameOf(anyString(), any())).thenReturn(Optional.empty());
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/db-connections");
        request.setContentType("application/json");
        request.setContent(json.getBytes(StandardCharsets.UTF_8));

        new AuditLogFilter(auditLogService, targetNamer, mock(ConversationReadTargets.class)).doFilter(request,
                new MockHttpServletResponse(), (req, res) -> req.getInputStream().readAllBytes());

        ArgumentCaptor<String> summary = ArgumentCaptor.forClass(String.class);
        verify(auditLogService).record(anyString(), anyString(), anyBoolean(), isNull(), summary.capture());
        return summary.getValue();
    }

    /** 저장한 쓰기(Data Endpoint)를 부른 값은 공통 입구가 넘겨받는 줄에만 남는다 — 그 줄의 값과, 값을 채운 문장에서도 가린다. */
    @Test
    void 저장한_쓰기를_부른_비밀값은_Write_줄의_값에도_문장에도_안_남는다() {
        AuditLogService auditLogService = mock(AuditLogService.class);
        Map<String, String> values = new LinkedHashMap<>();
        values.put("user_id", "alice");
        values.put("pin_token", "T0k-9931");
        WriteTrail trail = WriteTrail.via(WriteTrail.VIA_FORM).withEndpoint("ep-1", "owner1", values);

        new WriteAuditLine(auditLogService).asked("user1", "core", "UPDATE accounts SET pin = 'T0k-9931' "
                + "WHERE user_id = 'alice'", 0, null, null, trail);

        ArgumentCaptor<String> summary = ArgumentCaptor.forClass(String.class);
        verify(auditLogService).recordAs(anyString(), anyString(), anyString(), anyBoolean(), isNull(),
                summary.capture());
        assertThat(summary.getValue())
                .doesNotContain("T0k-9931")
                .contains("\"pin_token\":\"" + AuditLogService.MASKED + "\"")
                .contains("\"user_id\":\"alice\"")
                .contains("SET pin = '" + AuditLogService.MASKED + "' WHERE user_id = 'alice'");
    }

    @Test
    void 비밀이_아닌_이름은_값이_그대로_남는다() {
        assertThat(AuditLogService.maskIfSecret("userId", "alice")).isEqualTo("alice");
        assertThat(AuditLogService.maskIfSecret("universeId", "7")).isEqualTo("7");
        assertThat(AuditLogService.maskIfSecret("stopwords", "the")).isEqualTo("the");
        assertThat(AuditLogService.maskIfSecret("errorCode", "E42")).isEqualTo("E42");
        // LLM 출력·문맥 한도는 설정 변경 기록이 답해야 하는 값이다 — "token" 조각이 들어 있어도 비밀이 아니다.
        assertThat(AuditLogService.maskIfSecret("llmMaxTokens", "4096")).isEqualTo("4096");
        assertThat(AuditLogService.maskIfSecret("llmContextWindowTokens", "128000")).isEqualTo("128000");
        assertThat(AuditLogService.maskIfSecret("maxTokens", "2048")).isEqualTo("2048");
        assertThat(AuditLogService.maskIfSecret("token_type", "Bearer")).isEqualTo("Bearer");
        assertThat(AuditLogService.maskIfSecret("botAgentSteps", "3")).isEqualTo("3");
        assertThat(AuditLogService.maskIfSecret("footprint", "small")).isEqualTo("small");
        assertThat(AuditLogService.maskIfSecret("sourceKeySet", "true")).isEqualTo("true");
        assertThat(AuditLogService.maskIfSecret("keyIn", "HEADER")).isEqualTo("HEADER");
        assertThat(AuditLogService.maskArgument("maxTokens", 2048)).isEqualTo("2048");
    }
}
