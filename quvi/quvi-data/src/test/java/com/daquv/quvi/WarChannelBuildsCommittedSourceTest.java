package com.daquv.quvi;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.support.SpringBootServletInitializer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 모든 채널은 같은 source 에서 나온다. servlet WAR 도 commit 된 entry class 와 application.yml 을
 * 그대로 쓰고, WAR 빌드는 pom 의 packaging 만 바꾼다.
 *
 * Rule: DEP-D2
 */
class WarChannelBuildsCommittedSourceTest {

    @Test
    void entryClass_isTheServletEntryAsCommitted() {
        assertThat(SpringBootServletInitializer.class).isAssignableFrom(QuviApplication.class);

        SpringApplicationBuilder builder = new QuviApplication().configure(new SpringApplicationBuilder());

        assertThat(builder.build().getAllSources()).contains(QuviApplication.class);
    }

    @Test
    void warBuild_rewritesNeitherEntryClassNorApplicationYml() throws IOException {
        String warScript = Files.readString(repoRoot().resolve("script/deploy/war.sh"));

        assertThat(warScript)
                .as("WAR 빌드가 entry class 나 application.yml 을 고치면 WAR 는 어느 commit 에도 없는 것을 돌린다")
                .doesNotContain("QuviApplication.java")
                .doesNotContain("application.yml");
    }

    private static Path repoRoot() {
        Path cwd = Path.of("").toAbsolutePath();
        return Files.isDirectory(cwd.resolve("script")) ? cwd : cwd.getParent();
    }
}
