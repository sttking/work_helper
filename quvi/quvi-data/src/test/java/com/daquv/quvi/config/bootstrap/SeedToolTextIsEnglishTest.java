package com.daquv.quvi.config.bootstrap;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 표준 tool 의 모델이 읽는 문장(description·parameters·group 의 when)에 한글이 0 자다. tool 문장은 배포마다
 *          한 벌인 영어이고, 한국어 문장이 섞이면 그 tool 만 token 을 더 쓰고 영어 판 prompt 배포에 한국어가 실린다.
 *
 * Rule: CTX-C9
 */
@DisplayName("표준 tool 문장은 영어다")
class SeedToolTextIsEnglishTest {

    private static final Pattern HANGUL = Pattern.compile("[\\uAC00-\\uD7A3\\u1100-\\u11FF\\u3130-\\u318F]");

    @Test
    void noHangulOutsideComments() throws Exception {
        String yaml;
        try (InputStream in = new ClassPathResource("seed/tools.yaml").getInputStream()) {
            yaml = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        List<String> violations = new ArrayList<>();
        String[] lines = yaml.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            // 주석은 정비자의 메모라 대상이 아니다 — 모델에 실리지 않는다.
            if (line.stripLeading().startsWith("#")) continue;
            if (HANGUL.matcher(line).find()) {
                violations.add((i + 1) + ": " + line.strip().substring(0, Math.min(80, line.strip().length())));
            }
        }
        assertThat(violations).isEmpty();
    }
}
