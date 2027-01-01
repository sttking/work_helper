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
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 사용자 질문 원문과 SQL 본문이 로그 인자로 나가는 자리 = 0 (운영 소스 전체를 훑는다 —
 * 파일 목록을 두면 새 자리가 목록 밖에서 생긴다). 텍스트 로그는 Masking 이 걸리지 않는 기록이라
 * 질문의 고객명·조건값이 그대로 남는다. 길이·해시를 찍는 형태({@code sql.length()})는 통과한다.
 *
 * Rule: DM-I6
 */
class QuestionAndSqlBodyNeverLoggedTest {

    private static final Path MAIN_SOURCES = Paths.get("src/main/java");
    /** 앱 DB 의 준비된 문장(바인드 값 없음)을 찍는 느린 쿼리 신호 — 고객 DB 로 나가는 SQL 이 아니다. */
    private static final String APP_DB_STATEMENT_LOG = "ObservedDataSource.java";

    private static final Pattern LOG_CALL = Pattern.compile("\\blog\\.(trace|debug|info|warn|error)\\s*\\(");
    private static final Pattern STRING_LITERAL = Pattern.compile("\"(\\\\.|[^\"\\\\])*\"");
    private static final Pattern LENGTH_CALL = Pattern.compile("[\\w$.]+(\\(\\))?\\.(length|hashCode)\\(\\)");
    /** {@code x == null ? 0 : x.length()} 의 앞 절 — 본문이 아니라 null 검사다. */
    private static final Pattern NULL_CHECK = Pattern.compile("\\b\\w+(\\(\\))?\\s*(==|!=)\\s*null");
    /** 본문을 길이로 접어 주는 공용 호출({@code LlmBodyLog.bodyLength}) — 그 안의 본문 변수는 길이 하나가 된다. */
    private static final Pattern BODY_LENGTH_CALL =
            Pattern.compile("bodyLength\\s*\\((?:[^()]|\\([^()]*\\))*\\)");
    private static final Pattern BODY = Pattern.compile(
            "\\b(sql|agentSql|executableSql|goldSql|predSql|userResponse|sqlPreview|userQuestion|inputQuestion)\\b"
                    + "|\\b(getInputQuestion|getUserQuestion|getSqlQuery)\\(\\)(?!\\s*(==|\\.length))");

    @Test
    void productionSourcesLogNeitherQuestionNorSqlBody() throws IOException {
        List<String> offenders = new ArrayList<>();
        List<Path> files;
        try (Stream<Path> walk = Files.walk(MAIN_SOURCES)) {
            files = walk.filter(f -> f.toString().endsWith(".java")).sorted().toList();
        }
        assertThat(files).as("운영 소스를 찾지 못했다 — 작업 디렉터리가 quvi 모듈이어야 한다").isNotEmpty();
        for (Path file : files) {
            if (file.getFileName().toString().equals(APP_DB_STATEMENT_LOG)) {
                continue;
            }
            offenders.addAll(offendersIn(file, BODY));
        }
        assertThat(offenders).as("질문·SQL 본문을 로그 인자로 내는 자리").isEmpty();
    }

    private static List<String> offendersIn(Path file, Pattern body) throws IOException {
        List<String> offenders = new ArrayList<>();
        String source = Files.readString(file, StandardCharsets.UTF_8);
        Matcher call = LOG_CALL.matcher(source);
        while (call.find()) {
            String arguments = argumentsFrom(source, call.end());
            String bare = NULL_CHECK.matcher(LENGTH_CALL.matcher(BODY_LENGTH_CALL.matcher(
                    STRING_LITERAL.matcher(arguments).replaceAll("")).replaceAll("")).replaceAll("")).replaceAll("");
            if (body.matcher(bare).find()) {
                offenders.add(file.getFileName() + ": log(" + arguments.trim() + ")");
            }
        }
        return offenders;
    }

    private static String argumentsFrom(String source, int start) {
        int depth = 1;
        int i = start;
        boolean inString = false;
        while (i < source.length() && depth > 0) {
            char c = source.charAt(i);
            if (inString) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    inString = false;
                }
            } else if (c == '"') {
                inString = true;
            } else if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            }
            i++;
        }
        return source.substring(start, Math.max(start, i - 1));
    }
}
