package com.daquv.quviagent.llm.common;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.config.LlmConfig;

/**
 * OpenAI 꼴 provider 에서 받아쓰기 모델이 어느 wire 로 듣는지 — 프로세스 전역. key 는 {@code modelType|urlSpec|modelName}.
 *
 * <p>같은 vLLM 에 Transcriptions wire 로만 듣는 모델(Whisper·Qwen3-ASR)과 Chat Completions 의 {@code input_audio} 로만
 * 듣는 모델(Ultravox·Qwen-Omni)이 함께 올라가고, 모델 목록은 어느 쪽인지 말해 주지 않는다. 그래서 Transcriptions 로
 * 먼저 보내 보고, 그 모델이 받아쓰기 모델이 아니라는 답이 오면 chat 으로 보낸다 — 답은 모델당 한 번 기억한다
 * ({@link ImageInputSupport} 와 같은 이유로 static 이고 영속하지 않는다).
 */
@Slf4j
public final class DictationPathSupport {

    public enum Path {
        /** {@code POST …/v1/audio/transcriptions} — STT 모델. */
        TRANSCRIPTION,
        /** Chat Completions 의 {@code input_audio} part — 오디오를 받는 chat 모델. */
        CHAT
    }

    // Transcriptions wire 가 이 status 로 거부하면 그 모델(또는 그 server)은 받아쓰기 wire 가 아니다 — vLLM 은 ASR 이 아닌
    // 모델에 400, endpoint 가 없는 server 는 404·405 를 준다. 401·403·408·429·5xx 는 모델과 무관하다
    private static final Set<Integer> REFUSAL_STATUSES = Set.of(400, 404, 405, 415, 422);

    private static final Map<String, Path> KNOWN = new ConcurrentHashMap<>();

    private DictationPathSupport() {
    }

    /** 아는 답. 모르면 {@code null} — 호출자가 Transcriptions 부터 묻는다. */
    public static Path known(LlmConfig config) {
        return KNOWN.get(config.modelKey());
    }

    public static void record(LlmConfig config, Path path) {
        Path previous = KNOWN.put(config.modelKey(), path);
        if (previous != path) {
            log.info("받아쓰기 wire — {} → {}", config.modelKey(), path);
        }
    }

    public static void forget(LlmConfig config) {
        KNOWN.remove(config.modelKey());
    }

    /** Transcriptions wire 의 실패가 "이 모델은 받아쓰기 모델이 아니다" 인가 — 그때만 chat 으로 넘어간다. */
    public static boolean refusedTheModel(Throwable failure) {
        for (Throwable cur = failure; cur != null; cur = cur.getCause() == cur ? null : cur.getCause()) {
            if (cur instanceof LlmHttpException http) {
                return REFUSAL_STATUSES.contains(http.getStatusCode());
            }
        }
        return false;
    }
}
