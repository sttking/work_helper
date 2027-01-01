package com.daquv.quviagent.dictation;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.common.AudioTranscriptionClient;
import com.daquv.quviagent.llm.common.DictationPathSupport;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.config.LlmOverride;
import com.daquv.quviagent.llm.config.NodeLlmConfigFactory;
import com.daquv.quviagent.llm.dto.FinishReason;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.content.AudioPart;
import com.daquv.quviagent.llm.dto.content.LlmContent;
import com.daquv.quviagent.llm.dto.content.TextPart;
import lombok.extern.slf4j.Slf4j;

/**
 * 말로 입력(dictation) — 화면이 보낸 소리 한 조각을 받아쓰기 모델이 글로 받아쓴다. 결과는 입력창의 초안이고, quring 은 녹음을 저장하지 않는다
 * (CW-I15). quvi-data 의 {@code DictationService} 를 옮겼다.
 *
 * <p>받아쓰기 모델은 이름만 따로다(운영자가 설정 화면에서 고른다) — provider·URL·자격증명은 대화 LLM 의 것을 그대로 쓴다. 이름이 비면 마이크가 없다. provider 마다
 * 오디오가 가는 wire 가 다르다: Gemini 는 언어모델과 같은 호출(주소의 모델 자리만 받아쓰기 모델), gpt 는 Transcriptions, vLLM 은 Transcriptions 를 먼저 묻고 그 모델이
 * 거절하면 Chat Completions 의 {@code input_audio} 로 간다({@link DictationPathSupport}).
 */
@Slf4j
public class DictationService {

    /**
     * 한 요청이 나르는 소리의 상한. 사람이 말하는 길이의 상한이 아니다 — 화면이 긴 녹음을 1 MB 가 안 되는 조각으로 나눠 보낸다. base64 로 커져도
     * Gemini 가 한 요청에 받는 20 MB 안이고, Transcriptions 의 25 MB 와 quring-web 의 본문 상한 15 MB 보다 작다.
     */
    public static final long MAX_BYTES = 10L * 1024 * 1024;

    /** 모델에 주는 지시는 고정이다 — 사람의 말은 오디오이지 prompt 가 아니다. */
    static final String INSTRUCTION =
            "이 오디오에 담긴 말을 들리는 대로 받아써라. 한국어는 한국어로, 다른 언어는 그 언어로 쓴다. "
            + "\"음\", \"어\" 같은 필러는 뺀다. 설명이나 머리말 없이 받아쓴 텍스트만 출력한다. "
            + "들리는 말이 없으면 아무것도 출력하지 않는다.";

    static final String VERBATIM_INSTRUCTION =
            "이 오디오에 담긴 말을 빠뜨리거나 다듬지 말고 들리는 그대로 받아써라. 한국어는 한국어로, 다른 언어는 그 언어로 쓴다. "
            + "고쳐 말한 것도 둘 다 적는다. 설명이나 머리말 없이 받아쓴 텍스트만 출력한다. "
            + "들리는 말이 없으면 아무것도 출력하지 않는다.";

    private static final Pattern AUDIO_TYPE = Pattern.compile("^audio/[a-z0-9.+-]+$");

    private final Supplier<LlmConfig> base;
    private final Supplier<String> modelName;
    private final LlmHttpTransport transport;
    private final int maxSeconds;

    public sealed interface Result permits Text, Unavailable, Failed {
    }

    /** 받아쓴 글(trim). 들리는 말이 없으면 빈 문자열. */
    public record Text(String text) implements Result {
    }

    /** 받아쓸 모델이 없다 — 마이크가 서지 않는 배포다. */
    public record Unavailable() implements Result {
    }

    /** 이 녹음 한 건을 받아쓰지 못했다(차단·잘림·무응답). 다시 말하면 된다. */
    public record Failed(String why) implements Result {
    }

    /** provider 종류가 정하는, 녹음이 갈 수 있는 wire. */
    enum Wire {
        /** 언어모델과 같은 호출(inlineData). */
        GEMINI,
        /** Transcriptions 만 — gpt 의 Responses 는 오디오를 받지 않는다. */
        TRANSCRIPTION,
        /** Transcriptions 를 먼저, 그 모델이 거절하면 chat 의 input_audio. */
        TRANSCRIPTION_THEN_CHAT
    }

    /**
     * @param base      배포의 기본 모델의 config — 부를 때마다 읽어 등록·자격이 바뀐 것을 따른다. 없으면 null 을 준다
     * @param modelName 받아쓰기 모델의 이름 — 부를 때마다 읽어 운영자가 바꾼 것을 따른다. 비면 마이크가 없다
     * @param maxSeconds 배포가 정한 한 녹음의 상한(초). 0 이면 없다
     */
    public DictationService(Supplier<LlmConfig> base, Supplier<String> modelName, LlmHttpTransport transport, int maxSeconds) {
        this.base = base;
        this.modelName = modelName;
        this.transport = transport;
        this.maxSeconds = Math.max(0, maxSeconds);
    }

    public DictationService(Supplier<LlmConfig> base, Supplier<String> modelName, LlmHttpTransport transport) {
        this(base, modelName, transport, 0);
    }

    public DictationService(Supplier<LlmConfig> base, String modelName, LlmHttpTransport transport) {
        this(base, () -> modelName, transport);
    }

    private String name() {
        String name = modelName.get();
        return name == null ? "" : name.strip();
    }

    /** 한 녹음의 상한(초) — 화면이 지킨다. 0 이면 없다. */
    public int maxSeconds() {
        return maxSeconds;
    }

    /** 마이크가 서는가 — 받아쓰기 모델이 있고, provider 가 오디오를 보낼 wire 를 가질 때. */
    public boolean available() {
        LlmConfig b = base.get();
        return wireOf(name(), b == null ? null : b.getModelType()) != null;
    }

    /** 마이크가 없으면 {@code null}. */
    static Wire wireOf(String dictationModelName, String modelType) {
        if (dictationModelName == null || dictationModelName.isBlank() || modelType == null) {
            return null;
        }
        return switch (modelType.toLowerCase(Locale.ROOT)) {
            case "gemini" -> Wire.GEMINI;
            case "gpt" -> Wire.TRANSCRIPTION;
            case "vllm" -> Wire.TRANSCRIPTION_THEN_CHAT;
            default -> null;
        };
    }

    /** @param verbatim 고쳐 말한 것과 군말까지 들린 그대로. Transcriptions 는 본디 그렇게 적는다 */
    public Result transcribe(byte[] audio, String mimeType, boolean verbatim) {
        LlmConfig b = base.get();
        String name = name();
        Wire wire = wireOf(name, b == null ? null : b.getModelType());
        if (wire == null) {
            return new Unavailable();
        }
        // 공급자를 바꾸지 않으므로 자격을 다시 읽을 일이 없다.
        LlmConfig config = NodeLlmConfigFactory.mergeConfig(b, fixedOverride(name));
        return transcribe(config, wire, audio, mimeType, verbatim);
    }

    /** 받아쓰기는 창작이 아니다 — 온도 0. 모델 이름 말고 나머지는 대화 LLM 의 값 그대로다. */
    private static LlmOverride fixedOverride(String modelName) {
        LlmOverride override = new LlmOverride();
        override.setModelName(modelName);
        override.setTemperature(0.0);
        return override;
    }

    Result transcribe(LlmConfig config, Wire wire, byte[] audio, String mimeType, boolean verbatim) {
        if (audio == null || audio.length == 0) {
            return new Text("");
        }
        if (wire == Wire.GEMINI) {
            return transcribe(new LlmClient(config, transport), audio, mimeType, verbatim);
        }
        AudioPart part = new AudioPart(mimeOf(mimeType), audio);
        if (wire == Wire.TRANSCRIPTION || DictationPathSupport.known(config) != DictationPathSupport.Path.CHAT) {
            try {
                String text = new AudioTranscriptionClient(config, transport).transcribe(config, part);
                if (wire == Wire.TRANSCRIPTION_THEN_CHAT) {
                    DictationPathSupport.record(config, DictationPathSupport.Path.TRANSCRIPTION);
                }
                return new Text(text.trim());
            } catch (RuntimeException e) {
                if (wire == Wire.TRANSCRIPTION || !DictationPathSupport.refusedTheModel(e)) {
                    return failed(e);
                }
            }
        }
        Result viaChat = transcribe(new LlmClient(config, transport), audio, mimeType, verbatim);
        if (viaChat instanceof Text) {
            DictationPathSupport.record(config, DictationPathSupport.Path.CHAT);
        } else {
            // 같은 이름에 다른 모델이 올라갔을 수 있다 — 다음 녹음은 Transcriptions 부터 다시 묻는다
            DictationPathSupport.forget(config);
        }
        return viaChat;
    }

    Result transcribe(LlmClient client, byte[] audio, String mimeType, boolean verbatim) {
        if (audio == null || audio.length == 0) {
            return new Text("");
        }
        List<LlmContent> parts = new ArrayList<>();
        parts.add(new AudioPart(mimeOf(mimeType), audio));
        parts.add(TextPart.of(verbatim ? VERBATIM_INSTRUCTION : INSTRUCTION));
        LlmRequest request = LlmRequest.builder()
                .messages(new ArrayList<>(List.of(LlmMessage.userMultimodal(parts))))
                .verbatim(verbatim)
                .build();
        String id = "dictation-" + UUID.randomUUID();
        try {
            LlmResponse response = client.callLLM("dictation", request, id, null).join();
            if (response == null) {
                return new Failed("no answer");
            }
            if (response.getFinishReason() != null && response.getFinishReason() != FinishReason.STOP) {
                return new Failed("finishReason " + response.getFinishReason());
            }
            String text = response.getContent() == null ? "" : response.getContent().trim();
            return new Text(text);
        } catch (RuntimeException e) {
            return failed(e);
        }
    }

    private static Failed failed(RuntimeException e) {
        Throwable cause = e.getCause() != null ? e.getCause() : e;
        log.warn("[dictation] 받아쓰지 못함: {}", cause.toString());
        return new Failed(cause.getClass().getSimpleName());
    }

    /** {@code audio/webm;codecs=opus} → {@code audio/webm}: 모델은 컨테이너만 읽는다. 오디오가 아닌 것은 브라우저 녹음기의 기본값으로 본다. */
    static String mimeOf(String mimeType) {
        if (mimeType == null) {
            return "audio/webm";
        }
        String base = mimeType.split(";")[0].trim().toLowerCase(Locale.ROOT);
        return AUDIO_TYPE.matcher(base).matches() ? base : "audio/webm";
    }
}
