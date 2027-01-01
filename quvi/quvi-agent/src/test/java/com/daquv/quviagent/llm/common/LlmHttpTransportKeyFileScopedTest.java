package com.daquv.quviagent.llm.common;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: property — key file 하나에서 만든 자격 증명은 client 를 몇 번 새로 만들어 묻든 instance 에 하나만 만들어진다(node 마다
 * access token 을 다시 받지 않는다). key file 이 바뀌면 다음 요청이 새로 만들고, 만들다 실패한 것은 담기지 않아 다음 요청이 다시 만든다.
 */
class LlmHttpTransportKeyFileScopedTest {

    private final LlmHttpTransport transport = new LlmHttpTransport();

    @Test
    void oneKeyFileYieldsOneSharedObjectHoweverOftenItIsAskedFor(@TempDir Path dir) throws Exception {
        String keyFile = Files.writeString(dir.resolve("sa.json"), "{\"project_id\":\"p1\"}").toString();
        AtomicInteger built = new AtomicInteger();

        Object first = transport.keyFileScoped("kind", keyFile, () -> new Object[] {built.incrementAndGet()});
        for (int i = 0; i < 20; i++) {
            assertThat(transport.keyFileScoped("kind", keyFile, () -> new Object[] {built.incrementAndGet()}))
                    .isSameAs(first);
        }
        assertThat(built).hasValue(1);
    }

    @Test
    void differentKindsFromTheSameKeyFileAreKeptApart(@TempDir Path dir) throws Exception {
        String keyFile = Files.writeString(dir.resolve("sa.json"), "{}").toString();

        Object a = transport.keyFileScoped("a", keyFile, Object::new);
        Object b = transport.keyFileScoped("b", keyFile, Object::new);

        assertThat(a).isNotSameAs(b);
    }

    @Test
    void aReplacedKeyFileIsBuiltAgain(@TempDir Path dir) throws Exception {
        Path file = Files.writeString(dir.resolve("sa.json"), "{\"project_id\":\"p1\"}");
        String keyFile = file.toString();
        Object before = transport.keyFileScoped("kind", keyFile, Object::new);

        Files.writeString(file, "{\"project_id\":\"rotated-project\"}");

        assertThat(transport.keyFileScoped("kind", keyFile, Object::new)).isNotSameAs(before);
    }

    @Test
    void aFailedBuildIsNotKeptAndTheNextRequestTriesAgain(@TempDir Path dir) throws Exception {
        String keyFile = Files.writeString(dir.resolve("sa.json"), "{}").toString();

        assertThatThrownBy(() -> transport.keyFileScoped("kind", keyFile, () -> {
            throw new IllegalStateException("load failed");
        })).isInstanceOf(IllegalStateException.class);

        Object built = new Object();
        assertThat(transport.keyFileScoped("kind", keyFile, () -> built)).isSameAs(built);
    }
}
