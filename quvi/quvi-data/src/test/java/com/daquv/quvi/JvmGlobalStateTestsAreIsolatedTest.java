package com.daquv.quvi;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 로그를 붙잡아 읽거나({@code ListAppender}) JVM 기본 로케일을 바꾸는 테스트 클래스는 혼자 돈다
 * ({@code @Isolated}).
 *
 * <p>함정: 테스트 클래스는 동시에 돈다. logger 와 기본 로케일은 JVM 에 하나라, 붙잡은 목록을 읽는 사이 다른 클래스가 같은
 * logger 에 쓰면 {@code ConcurrentModificationException}, 옆 클래스가 Spring 을 띄우면 logback 재초기화로 appender 가 떨어져
 * 줄이 0개, 로케일을 바꾼 사이에는 다른 클래스의 대소문자 변환·숫자 서식이 어긋난다. 처음 들어올 때는 거의 늘 통과하고
 * main 에서 가끔만 떨어져 이 검사 없이는 잡히지 않는다.
 */
class JvmGlobalStateTestsAreIsolatedTest {

    private static final Pattern CAPTURES_LOGS =
            Pattern.compile("^import ch\\.qos\\.logback\\.core\\.read\\.ListAppender;", Pattern.MULTILINE);
    private static final Pattern SETS_LOCALE = Pattern.compile("\\bLocale\\.setDefault\\(");
    private static final Pattern ISOLATED = Pattern.compile("^@Isolated\\b", Pattern.MULTILINE);

    @Test
    void testsThatTouchJvmGlobalStateRunAlone() throws IOException {
        List<String> violations = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Paths.get("src/test/java"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                String source = Files.readString(file);
                boolean touches = CAPTURES_LOGS.matcher(source).find() || SETS_LOCALE.matcher(source).find();
                if (touches && !ISOLATED.matcher(source).find()) {
                    violations.add(file.toString());
                }
            }
        }

        assertThat(violations)
                .as("로그를 붙잡거나 기본 로케일을 바꾸는데 @Isolated 가 없는 테스트 — 클래스에 @Isolated 를 붙인다:\n"
                        + String.join("\n", violations))
                .isEmpty();
    }
}
