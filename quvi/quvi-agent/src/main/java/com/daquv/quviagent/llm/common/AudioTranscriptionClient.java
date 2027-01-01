package com.daquv.quviagent.llm.common;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.daquv.quviagent.llm.egress.EgressTls;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.content.AudioPart;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * OpenAI Transcriptions wire({@code POST …/v1/audio/transcriptions}) — 말로 입력(dictation)이 STT 모델을 부르는 길.
 * 운영자 URL·API key·custom header 는 그 provider 의 본 호출과 같고, 모델 이름만 받아쓰기 모델이다.
 *
 * <p>계약: 녹음은 요청 안에서만 산다 — 보내고 버린다. 실패는 {@link LlmHttpClient} 의 예외 체계 그대로다.
 */
public final class AudioTranscriptionClient {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private final LlmHttpClient httpClient;

    public AudioTranscriptionClient(LlmConfig config, LlmHttpTransport transport) {
        // 내부망 vLLM 만 TLS 검증을 건너뛸 수 있다 — VllmClient 와 같은 단일 플래그. gpt 는 공인 CA 라 늘 검증한다
        boolean insecureTls = "vllm".equalsIgnoreCase(config.getModelType()) && EgressTls.insecureEnabled();
        this.httpClient = new LlmHttpClient(transport,
                LlmHttpClient.Options.DEFAULT.withVersion(HttpClient.Version.HTTP_1_1).withInsecureTls(insecureTls),
                transport.signerFor(config))
                .withEndpoints(config.getUrlSpec(), List.of(OpenAiUrlNormalizer::audioTranscriptions));
    }

    /** 받아쓴 글(trim 전). 모델이 아무것도 못 들으면 빈 문자열. */
    public String transcribe(LlmConfig config, AudioPart audio) {
        String boundary = "quvi-dictation-" + UUID.randomUUID();
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "multipart/form-data; boundary=" + boundary);
        headers.put("Accept", "application/json");
        if (config.getApiKey() != null && !config.getApiKey().isEmpty()) {
            headers.put("Authorization", "Bearer " + config.getApiKey());
        }
        CustomHeaders.apply(headers, config);
        String response = httpClient.post(OpenAiUrlNormalizer.audioTranscriptions(config.getUrl()),
                multipart(boundary, config.getModelName(), audio), headers, Duration.ofSeconds(300));
        try {
            JsonNode root = MAPPER.readTree(response);
            return root.path("text").asText("");
        } catch (Exception e) {
            throw new LlmResponseParseException("transcription response is not JSON", "HTTP", e);
        }
    }

    /**
     * {@code model}·{@code response_format=json}·{@code temperature=0} 과 녹음 파일 하나. 파일 이름의 확장자가 컨테이너를
     * 말한다 — OpenAI 는 그것으로 형식을 가른다.
     */
    static byte[] multipart(String boundary, String model, AudioPart audio) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(audio.getData().length + 512);
        field(out, boundary, "model", model);
        field(out, boundary, "response_format", "json");
        field(out, boundary, "temperature", "0");
        write(out, "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"recording." + audio.format() + "\"\r\n"
                + "Content-Type: " + audio.getMediaType() + "\r\n\r\n");
        out.writeBytes(audio.getData());
        write(out, "\r\n--" + boundary + "--\r\n");
        return out.toByteArray();
    }

    private static void field(ByteArrayOutputStream out, String boundary, String name, String value) {
        write(out, "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n"
                + value + "\r\n");
    }

    private static void write(ByteArrayOutputStream out, String text) {
        out.writeBytes(text.getBytes(StandardCharsets.UTF_8));
    }
}
