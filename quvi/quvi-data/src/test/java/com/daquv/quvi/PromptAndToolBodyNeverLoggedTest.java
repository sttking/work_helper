package com.daquv.quvi;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 프롬프트 전문과 도구 응답 전문이 로그 인자로 나가는 자리 = 0.
 *
 * <p>텍스트 로그는 Masking 이 걸리지 않는 유일한 기록 표면이다 — 결과 값을 가려 저장해도 같은 값이
 * 프롬프트 전문으로 로그 파일에 찍히면 아무것도 닫히지 않는다. 그 파일은 순환·수집까지 가고
 * 운영자 agent 의 {@code GetLog} 가 그대로 읽는다.
 *
 * <p>되살아나는 방식은 "디버깅하다 한 줄 되돌리는 것"이라 파일 전수로 잠근다. 길이를 지역 변수로
 * 뽑아 찍는 형태는 통과한다({@code promptLength}) — 낱말 경계로 보기 때문이다.
 *
 * Rule: DM-I6
 */
class PromptAndToolBodyNeverLoggedTest {

    /**
     * 본문을 담은 변수들 — <b>낱말 그대로</b> 인자에 서면 위반이다. 뒤에 {@code .} 이 붙은 형태
     * ({@code llmResponse.hasToolCalls()})는 본문이 아니라 그 응답의 성질을 묻는 것이라 통과시킨다.
     */
    private static final List<String> BODY_VALUES = List.of(
            "prompt", "toolResponse", "requestBodyStr", "responseBody", "llmResponse", "answer", "text",
            "response", "raw", "rawResponse", "rawBody", "cleaned", "repaired", "extracted", "trimmed", "input", "result",
            // 도구 인자 — ExecuteSql 의 sql 은 조건 값을, 외부 MCP 도구의 인자는 비밀을 싣는다. 이름만 찍는다.
            "arguments", "toolCall");

    /** 본문을 꺼내는 호출 — 어디에 있든 위반이다. {@code substring} 은 본문 일부를 빼내는 우회로다. */
    private static final List<String> BODY_ACCESSORS = List.of(
            "getSystemPrompt", "getContent", "substring");

    /** 본문을 쥐는 자리들 — 도구 관문. */
    private static final List<Path> GUARDED_FILES = List.of(
            Paths.get("src/main/java/com/daquv/quvi/agent/common/tool/ToolDispatcher.java"));

    private static final Pattern LOG_CALL = Pattern.compile("\\blog\\.(trace|debug|info|warn)\\s*\\(");
    private static final Pattern STRING_LITERAL = Pattern.compile("\"(\\\\.|[^\"\\\\])*\"");
    /** 길이만 남기는 형태는 통과시킨다 — {@code prompt.length()} 는 본문이 아니라 수 하나다. */
    private static final Pattern LENGTH_CALL = Pattern.compile("[\\w$.]+(\\(\\))?\\.length\\(\\)");
    /** 본문을 길이로 접어 주는 공용 호출 — 본문 변수가 로그 인자에 나타나도 되는 유일한 형태다. */
    private static final Pattern BODY_LENGTH_CALL =
            Pattern.compile("bodyLength\\s*\\((?:[^()]|\\([^()]*\\))*\\)");

    @Test
    void noGuardedFileLogsAPromptOrToolResponseBody() throws IOException {
        List<Path> files = new ArrayList<>(GUARDED_FILES);
        for (Path file : GUARDED_FILES) {
            assertThat(Files.exists(file))
                    .as("지켜야 할 파일이 옮겨졌다 — 목록을 새 자리로 갱신하라: %s", file)
                    .isTrue();
        }

        List<String> offenders = new ArrayList<>();
        for (Path file : files) {
            String source = Files.readString(file, StandardCharsets.UTF_8);
            for (String arguments : logCallArguments(source)) {
                for (String name : BODY_VALUES) {
                    if (Pattern.compile("\\b" + name + "\\b(?!\\s*\\.)").matcher(arguments).find()) {
                        offenders.add(file.getFileName() + ": log(" + arguments.trim() + ")");
                    }
                }
                for (String accessor : BODY_ACCESSORS) {
                    if (Pattern.compile("\\b" + accessor + "\\s*\\(").matcher(arguments).find()) {
                        offenders.add(file.getFileName() + ": log(" + arguments.trim() + ")");
                    }
                }
            }
        }

        assertThat(offenders)
                .as("프롬프트·응답 본문은 길이만 남긴다 — 로그 파일에는 Masking 도 at-rest 암호화도 걸리지 않는다")
                .isEmpty();
    }

    /**
     * 로그 호출의 인자 목록. 문자열 리터럴은 걷어낸다(메시지 안의 낱말은 값이 아니다), 길이 호출도
     * 걷어낸다({@code prompt.length()} 는 본문이 아니다).
     */
    private static List<String> logCallArguments(String source) {
        List<String> out = new ArrayList<>();
        Matcher call = LOG_CALL.matcher(source);
        while (call.find()) {
            int depth = 1;
            int i = call.end();
            while (i < source.length() && depth > 0) {
                char c = source.charAt(i);
                if (c == '(') depth++;
                else if (c == ')') depth--;
                i++;
            }
            String arguments = source.substring(call.end(), Math.max(call.end(), i - 1));
            String withoutLiterals = STRING_LITERAL.matcher(arguments).replaceAll("");
            String withoutLengths = LENGTH_CALL.matcher(withoutLiterals).replaceAll("");
            out.add(BODY_LENGTH_CALL.matcher(withoutLengths).replaceAll(""));
        }
        return out;
    }
}
