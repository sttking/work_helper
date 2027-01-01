package com.daquv.quvi.config.bootstrap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * 표준 prompt(seed) 를 어느 언어 판으로 심는가 — 배포 설정 {@code quvi.seed.prompt-language}.
 *
 * <p>한국어 판이 manifest 의 {@code file} 자리 그대로이고, 다른 언어 판은 같은 이름으로 {@code prompts/<언어>/} 아래 있다.
 * 언어를 바꾸면 다음 기동이 표준 prompt 행을 그 판으로 맞춘다 — 제품 소유 행이라 다른 표준값 갱신과 같은 길이다.
 * 운영자 행·custom context 는 건드리지 않는다.
 *
 * <p>함정: 판이 하나라도 없으면 기동을 막는다 — 없는 판을 조용히 한국어로 메우면 "영어로 심었다" 고 믿는 배포에 섞인
 * 언어가 남고, 그 사실은 대화의 답이 이상해질 때에야 드러난다.
 */
@Component
public class SeedPromptLanguage {

    public static final String KOREAN = "ko";
    public static final List<String> SUPPORTED = List.of(KOREAN, "en");
    private static final String PROMPT_DIR = "prompts/";

    private final String code;

    public SeedPromptLanguage(@Value("${quvi.seed.prompt-language:ko}") String language) {
        String normalized = language == null || language.isBlank() ? KOREAN : language.trim().toLowerCase(Locale.ROOT);
        if (!SUPPORTED.contains(normalized)) {
            throw new IllegalStateException("quvi.seed.prompt-language=" + language + " 은 지원하지 않는 언어다 — 가능: "
                    + SUPPORTED);
        }
        this.code = normalized;
    }

    public String code() {
        return code;
    }

    /** manifest 의 {@code file}(seed/ 기준) → 이 언어 판의 자리. 한국어면 그대로다. */
    String file(String manifestFile) {
        if (KOREAN.equals(code) || manifestFile == null || !manifestFile.startsWith(PROMPT_DIR)) {
            return manifestFile;
        }
        return PROMPT_DIR + code + "/" + manifestFile.substring(PROMPT_DIR.length());
    }

    /** 이 언어 판이 없는 manifest 항목이 있으면 기동을 막는다. */
    void requireAll(List<String> manifestFiles) {
        List<String> missing = manifestFiles.stream()
                .map(this::file)
                .filter(f -> !new ClassPathResource("seed/" + f).exists())
                .toList();
        if (!missing.isEmpty()) {
            throw new IllegalStateException("quvi.seed.prompt-language=" + code + " 인데 그 판의 표준 prompt 가 없다: "
                    + missing);
        }
    }
}
