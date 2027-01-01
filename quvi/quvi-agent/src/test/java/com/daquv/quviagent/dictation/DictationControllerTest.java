package com.daquv.quviagent.dictation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.llm.common.LlmHttpTransport;

/**
 * Purpose: boundary — {@code POST /api/dictation} 의 거절은 화면이 갈라 읽는 상태 그대로 나간다(400 빈 녹음 · 401 신원 없음 ·
 * 403 모델 없음 · 413 너무 큼 · 502 받아쓰지 못함). 어느 것도 500 으로 뭉개지지 않고, 받아쓴 글은 200 으로 나간다. 녹음의 형식은
 * 본문의 {@code Content-Type} 이 말한다(quvi {@code DictationControllerTest} 를 옮겼다).
 */
class DictationControllerTest {

    private static final String BEARER = "Bearer t";

    private final AtomicReference<DictationService.Result> answer = new AtomicReference<>();
    private final AtomicReference<String> heardType = new AtomicReference<>();
    private final AtomicReference<Boolean> everyWord = new AtomicReference<>();
    private final DictationService dictation = new DictationService(() -> null, "", new LlmHttpTransport()) {
        @Override
        public Result transcribe(byte[] audio, String mimeType, boolean verbatim) {
            heardType.set(mimeType);
            everyWord.set(verbatim);
            return answer.get();
        }
    };
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new DictationController(
            auth -> BEARER.equals(auth) ? Optional.of(new PersonKey("u1", "User One")) : Optional.empty(), dictation))
            .build();

    @Test
    void anEmptyRecordingIs400() throws Exception {
        mvc.perform(post(DictationController.PATH).header(HttpHeaders.AUTHORIZATION, BEARER).contentType("audio/webm")
                        .content(new byte[0]))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("request.invalid"));
    }

    @Test
    void aRecordingOverTheLimitIs413() throws Exception {
        mvc.perform(post(DictationController.PATH).header(HttpHeaders.AUTHORIZATION, BEARER).contentType("audio/webm")
                        .content(new byte[(int) DictationService.MAX_BYTES + 1]))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("dictation.tooLarge"));
    }

    @Test
    void noDictationModelIs403() throws Exception {
        answer.set(new DictationService.Unavailable());
        mvc.perform(post(DictationController.PATH).header(HttpHeaders.AUTHORIZATION, BEARER).contentType("audio/webm")
                        .content(new byte[]{1}))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("dictation.unavailable"));
    }

    @Test
    void notTranscribedIs502() throws Exception {
        answer.set(new DictationService.Failed("provider down"));
        mvc.perform(post(DictationController.PATH).header(HttpHeaders.AUTHORIZATION, BEARER).contentType("audio/webm")
                        .content(new byte[]{1}))
                .andExpect(status().isBadGateway()).andExpect(jsonPath("$.code").value("dictation.failed"));
    }

    @Test
    void theTranscriptIs200AndTheRecordersFormatReachesTheModel() throws Exception {
        answer.set(new DictationService.Text("안녕"));
        mvc.perform(post(DictationController.PATH).header(HttpHeaders.AUTHORIZATION, BEARER)
                        .contentType("audio/webm;codecs=opus").content(new byte[]{1}))
                .andExpect(status().isOk()).andExpect(jsonPath("$.text").value("안녕"));
        assertThat(heardType.get()).startsWith("audio/webm");
        assertThat(everyWord.get()).isFalse();

        mvc.perform(post(DictationController.PATH + "?verbatim=true").header(HttpHeaders.AUTHORIZATION, BEARER)
                        .contentType("audio/wav").content(new byte[]{1}))
                .andExpect(status().isOk());
        assertThat(everyWord.get()).isTrue();
    }

    @Test
    void noIdentityIs401AndNothingIsHeard() throws Exception {
        answer.set(new DictationService.Text("들리면 안 된다"));
        mvc.perform(post(DictationController.PATH).contentType("audio/webm").content(new byte[]{1}))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("auth.required"));
        assertThat(heardType.get()).isNull();
    }
}
