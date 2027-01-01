package com.daquv.quvi;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-11-13, CI 의 매 빌드가 test 소스 1,432개를 두 번 더 컴파일했다(빌드당 ~100초). 이름만
 * class 를 바꾸고 file 은 둔 test 5개에 {@code <file 이름>.class} 가 생기지 않아, maven-compiler 가 그 file 을
 * 늘 stale 로 보고 module 전체를 다시 컴파일했다. javac 는 package-private class 의 이름 불일치를 막지 않는다.
 */
class SourceFileNamesItsTypeTest {

    private static final List<Path> ROOTS = List.of(Paths.get("src/main/java"), Paths.get("src/test/java"));

    @Test
    void everySourceFileDeclaresATypeNamedAfterIt() throws IOException {
        List<String> mismatched = new ArrayList<>();
        for (Path root : ROOTS) {
            try (Stream<Path> files = Files.walk(root)) {
                for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                    String name = file.getFileName().toString().replace(".java", "");
                    if (name.equals("package-info") || name.equals("module-info")) {
                        continue;
                    }
                    Pattern declaration = Pattern.compile(
                            "\\b(class|interface|enum|record|@interface)\\s+" + Pattern.quote(name) + "\\b");
                    if (!declaration.matcher(Files.readString(file, StandardCharsets.UTF_8)).find()) {
                        mismatched.add(root.relativize(file).toString());
                    }
                }
            }
        }
        assertThat(mismatched).as("file 이름과 같은 이름의 type 이 없는 소스 — file 이름을 class 에 맞출 것").isEmpty();
    }
}
