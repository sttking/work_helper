package com.daquv.quvi.config.bootstrap;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 기동이 되돌린 이름은 새 main 의 커밋 기록에 남고, 기록 폭에 다 들지 않으면 뺀 이름의 수를 적는다
 * — 남은 이름과 뺀 수를 더하면 되돌린 이름의 수가 된다.
 *
 * Rule: CTX-C1
 */
class SeedCommitMessageTest {

    private static final int COMMIT_MESSAGE_MAX_BYTES = 1000;
    private static final Pattern OMITTED = Pattern.compile("이름 (\\d+)개 생략");

    @Test
    void namesThatFitAreAllRecordedWithoutOmission() {
        SeedLoader.Changes changes = new SeedLoader.Changes();
        changes.updated.add("tool:SearchTable");
        changes.retired.add("prompt:seed/old");

        String message = changes.commitMessage();

        assertThat(message).contains("(갱신: tool:SearchTable)").contains("(내림: prompt:seed/old)")
                .doesNotContain("생략");
    }

    @Test
    void namesPastTheWidthAreCountedNotSilentlyDropped() {
        SeedLoader.Changes changes = new SeedLoader.Changes();
        for (int i = 0; i < 81; i++) changes.updated.add("tool:StandardTool" + i);
        for (int i = 0; i < 25; i++) changes.updated.add("prompt:표준 프롬프트 " + i + "/seed - system");
        int reverted = changes.updated.size();

        String message = changes.commitMessage();

        assertThat(message.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(COMMIT_MESSAGE_MAX_BYTES);
        Matcher omitted = OMITTED.matcher(message);
        assertThat(omitted.find()).as("폭을 넘었다는 표시가 기록에 있다: %s", message).isTrue();
        int recorded = (int) changes.updated.stream().filter(name -> message.contains(name + ",")
                || message.contains(name + ")")).count();
        assertThat(recorded + Integer.parseInt(omitted.group(1))).isEqualTo(reverted);
    }
}
