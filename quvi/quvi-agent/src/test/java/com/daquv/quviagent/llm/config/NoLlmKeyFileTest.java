package com.daquv.quviagent.llm.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Purpose: invariant — quring keeps LLM and web search credentials only sealed in the database: the one place that names the
 * earlier {@code quvi_llm_key.json} is the first start's LLM move, which reads it once and seals what it holds; no other
 * code names that file or the {@code KEYS_DIR} mount it came through, so a key file left on a host is never read again.
 *
 * Rule: LLM-I25, LLM-I26, LLM-I27
 */
class NoLlmKeyFileTest {

    // 첫 기동의 LLM 이전 — 옛 키 파일을 한 번 읽어 봉인하는 유일한 자리.
    private static final String FIRST_START_READER = "LlmImport.java";

    @Test
    void onlyTheFirstStartsLlmMoveNamesTheLlmKeyFileOrItsMount() throws IOException {
        List<String> hits;
        try (Stream<Path> files = Files.walk(Path.of("src/main"))) {
            hits = files.filter(Files::isRegularFile).filter(f -> {
                try {
                    String text = Files.readString(f);
                    return text.contains("quvi_llm_key") || text.contains("KEYS_DIR");
                } catch (IOException e) {
                    return false;
                }
            }).map(f -> f.getFileName().toString()).toList();
        }

        assertThat(hits).containsExactly(FIRST_START_READER);
    }
}
