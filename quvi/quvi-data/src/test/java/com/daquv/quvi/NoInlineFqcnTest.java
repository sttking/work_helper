package com.daquv.quvi;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 운영 코드는 클래스를 import 로 쓰고 코드 안에 패키지까지 풀어 쓰지 않는다. 이름이 다른 클래스를 가려서 풀네임이 불가피한 곳
 * ({@code java.util.Date} 가 import 된 곳의 {@code java.sql.Date}) 만 허용한다. 주석·문자열·import·JPQL(저장소 인터페이스의 enum 리터럴)은 보지 않는다.
 */
class NoInlineFqcnTest {

    // 패키지 뿌리를 나열하지 않는다 — 나열하면 목록 밖(lombok·io·reactor 등)의 풀네임이 그대로 통과한다. this/super 는 대문자 필드 접근이라 뺀다.
    private static final Pattern FQCN = Pattern.compile(
            "(?<![\\w.])(?!(?:this|super)\\.)[a-z][a-z0-9]*\\.(?:[a-z][a-z0-9]*\\.)*[A-Z]\\w*");
    private static final Pattern STRING_LITERAL = Pattern.compile("\"(?:[^\"\\\\]|\\\\.)*\"");
    private static final Set<String> SHADOWED = Set.of("java.sql.Date");

    @Test
    void productionCodeNamesClassesThroughImports() throws IOException {
        List<String> violations = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Paths.get("src/main/java"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java"))
                    .filter(f -> !f.getFileName().toString().endsWith("Repository.java")).toList()) {
                scan(file, violations);
            }
        }

        assertThat(violations).as("코드 안에 풀네임으로 쓴 클래스 — import 로 옮기세요:\n" + String.join("\n", violations))
                .isEmpty();
    }

    private static void scan(Path file, List<String> violations) throws IOException {
        List<String> lines = Files.readAllLines(file);
        boolean inBlockComment = false;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            String code = line;
            if (inBlockComment) {
                int end = code.indexOf("*/");
                if (end < 0) continue;
                inBlockComment = false;
                code = code.substring(end + 2);
            }
            code = STRING_LITERAL.matcher(code).replaceAll("\"\"");
            int start = code.indexOf("/*");
            if (start >= 0) {
                int end = code.indexOf("*/", start + 2);
                if (end < 0) {
                    inBlockComment = true;
                    code = code.substring(0, start);
                } else {
                    code = code.substring(0, start) + code.substring(end + 2);
                }
            }
            int lineComment = code.indexOf("//");
            if (lineComment >= 0) code = code.substring(0, lineComment);
            String trimmed = code.strip();
            if (trimmed.startsWith("import ") || trimmed.startsWith("package ")) continue;
            Matcher m = FQCN.matcher(code);
            while (m.find()) {
                if (!SHADOWED.contains(m.group())) {
                    violations.add(file + ":" + (i + 1) + " " + m.group());
                }
            }
        }
    }
}
