package com.daquv.quviagent.llm.gemini;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.content.AudioPart;
import com.daquv.quviagent.llm.dto.content.LlmContent;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 받아쓰기 전용 모델({@code gemini-3.5-transcribe}, {@code gemini-transcribe-1})의 generateContent 모양. 일반 모델과 달리
 * 오디오와 받아쓰기 설정만 받는다 — 지시문·temperature·thinkingConfig 는 싣지 않는다.
 */
final class GeminiTranscription {

    /** {@code @} 뒤는 qap 에 부르는 위치를 고르는 이름이다({@code gemini-3.5-transcribe@us}). */
    private static final Pattern NAME = Pattern.compile("-transcribe(?:[-@]|$)");

    /** SMART 는 필러를 빼고 고쳐 말한 것을 정리한다. 언어는 비워 모델이 알아낸다 — 한국어에 영어 용어가 섞인다. */
    static Map<String, Object> generationConfig(LlmRequest request) {
        return Map.of("audioTranscriptionConfig", Map.of("mode", request.isVerbatim() ? "VERBATIM" : "SMART"));
    }

    private GeminiTranscription() {
    }

    /** 전용 모델에 녹음을 보내는 요청인지. 녹음이 없는 요청(연결 시험의 글)은 보통 모양 그대로 간다. */
    static boolean applies(LlmConfig config, LlmRequest request) {
        String model = config.getModelName();
        return model != null && NAME.matcher(model.toLowerCase(Locale.ROOT)).find()
                && !recordings(request).isEmpty();
    }

    /** 녹음만 남긴 메시지. */
    static List<LlmMessage> messages(LlmRequest request) {
        return List.of(LlmMessage.userMultimodal(recordings(request)));
    }

    private static List<LlmContent> recordings(LlmRequest request) {
        List<LlmContent> audio = new ArrayList<>();
        for (LlmMessage message : request.getMessages()) {
            if (message.hasMultimodalParts()) {
                message.getParts().stream().filter(AudioPart.class::isInstance).forEach(audio::add);
            }
        }
        return audio;
    }

    /**
     * 받아쓴 글 — text part 를 잇고, 하나도 없을 때만 {@code audioTranscription} part 를 읽는다(둘 다 읽으면 같은 말이 두 번 적힌다).
     *
     * @param parts 첫 candidate 의 {@code content.parts}. 없거나 비면 들리는 말이 없던 것이라 빈 글이다
     * @return 아는 종류의 part 가 하나도 없으면 null — 못 읽은 답이지 조용한 녹음이 아니다
     */
    static String textOf(JsonNode parts) {
        List<String> texts = new ArrayList<>();
        List<String> transcriptions = new ArrayList<>();
        boolean known = parts.isEmpty();
        for (JsonNode part : parts) {
            if (part.path("thought").asBoolean() || part.has("thoughtSignature")) {
                known = true;
            }
            if (part.path("text").isTextual() && !part.path("thought").asBoolean()) {
                texts.add(part.get("text").asText());
            }
            String words = wordsOf(part.path("audioTranscription"));
            if (words != null) {
                transcriptions.add(words);
            }
        }
        if (!texts.isEmpty()) {
            return String.join("", texts).trim();
        }
        if (!transcriptions.isEmpty()) {
            return String.join(" ", transcriptions).trim();
        }
        return known ? "" : null;
    }

    private static String wordsOf(JsonNode transcription) {
        if (transcription.path("text").isTextual()) {
            return transcription.get("text").asText();
        }
        JsonNode words = transcription.path("words");
        if (!words.isArray()) {
            return null;
        }
        List<String> read = new ArrayList<>();
        for (JsonNode word : words) {
            if (word.path("word").isTextual()) {
                read.add(word.get("word").asText());
            }
        }
        return read.isEmpty() && !words.isEmpty() ? null : String.join(" ", read);
    }
}
