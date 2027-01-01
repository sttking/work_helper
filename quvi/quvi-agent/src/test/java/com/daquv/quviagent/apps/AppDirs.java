package com.daquv.quviagent.apps;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.TestPeople;

/** 시험이 임시 디렉터리에 앱을 놓는 도구와, "Bearer iss|sub" 를 그 사람으로 보는 시험용 검증기. */
final class AppDirs {

    static final String ADA = "Bearer https://idp.example/realm|ada";

    private AppDirs() {
    }

    static Path app(Path root, String id, String name, String... pathAndContent) {
        write(root.resolve(id).resolve("manifest.json"), "{\"id\":\"" + id + "\",\"name\":\"" + name + "\"}");
        for (int i = 0; i < pathAndContent.length; i += 2) {
            write(root.resolve(id).resolve(pathAndContent[i]), pathAndContent[i + 1]);
        }
        return root.resolve(id);
    }

    static void write(Path file, String content) {
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, content.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static IdentityVerifier verifier() {
        return TestPeople.verifier();
    }
}
