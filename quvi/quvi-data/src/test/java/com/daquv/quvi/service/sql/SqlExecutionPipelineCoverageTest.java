package com.daquv.quvi.service.sql;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 후처리를 거치지 않은 문장이 실행에 도달할 길이 <b>구조적으로</b> 없다.
 *
 * <p>첫째 잠금은 타입이 한다: 실행 메서드가 실행문 타입만 받고 그 타입의 생성자는 관문 둘만 부른다.
 * 그래서 여기서 세는 것은 <b>그 생성자를 부르는 자리</b>다 — 하나라도 늘면 잠금이 그만큼 헐거워진다. 실행기 아래의
 * transport 가 문장을 공개로 받으면 이 잠금을 옆으로 돌아가므로, 그 입구도 함께 본다.
 *
 * <p>둘째 잠금은 근거다: 권한 축 밖에 서는 문장은 왜 그런지를 그 자리에 적는다. 빈 문자열이나
 * 변수로 미루면 판정이 유예되므로, 호출 자리에 리터럴이 있는지까지 본다.
 *
 * <p>셋째 잠금은 주체다: 셰이핑 밖에 선다는 것이 아무 권한도 안 탄다는 뜻이 아니므로, 실행기로 가는
 * 문장에는 그 실행이 누구 권한으로 나가는지가 실려 있어야 한다. 비운 자리는 전송 경계가 채운다.
 *
 * <p><b>새 실행 경로가 늘면 이 테스트가 깨진다 — 그게 목적이다.</b>
 *
 * Rule: SX-A2, SX-I6, SX-I7, SX-I8, SX-I9
 */
class SqlExecutionPipelineCoverageTest {

    private static final Path MAIN_JAVA = Paths.get("src/main/java");

    /** 실행문을 만드는 유일한 연산. */
    private static final Pattern CONSTRUCTION = Pattern.compile("new\\s+ExecutableSql\\s*\\(");

    /** 실행문을 만들 수 있는 파일 — 관문 둘과, 그것을 감싸기만 하는 타입 자신. */
    private static final Set<String> MAY_CONSTRUCT = Set.of(
            "SemanticSqlGateway.java",
            "PhysicalSqlGateway.java",
            // wrapped(): 이미 만들어진 문장을 바깥 SELECT 로 감싸기만 한다(치환 불가).
            "ExecutableSql.java");

    /** 고객 DB 로 문장을 내보내는 실행기 — 공용 실행기와, 자기 핸들을 쥐는 야자 실측기. */
    private static final Set<String> EXECUTORS = Set.of(
            "SqlExecutor.java",
            "QueryGuardExecuteService.java");

    /**
     * 공개 메서드의 파라미터 목록. 문장을 문자열로 받는 <b>입구</b>만 본다 — 안쪽 private 헬퍼가
     * 문자열을 다루는 것은 문제가 아니다(실행문을 이미 풀어 쥐고 있다).
     */
    private static final Pattern PUBLIC_SIGNATURE =
            Pattern.compile("public\\s+[\\w.<>\\[\\],\\s]+?\\w+\\s*\\(([^)]*)\\)");

    /** 실행 대상 문장을 뜻하는 파라미터 이름. */
    private static final Pattern SQL_STRING_ARGUMENT =
            Pattern.compile("String\\s+(?:sql|cleanSql|physicalSql|rawSql)\\b");

    @Test
    void onlyTheTwoGatewaysCanMakeAnExecutableStatement() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path file : javaFiles()) {
            String source = Files.readString(file, StandardCharsets.UTF_8);
            if (!CONSTRUCTION.matcher(source).find()) {
                continue;
            }
            String name = file.getFileName().toString();
            if (!MAY_CONSTRUCT.contains(name)) {
                offenders.add(name);
            }
        }
        assertThat(offenders)
                .as("후처리를 거치지 않은 문장은 실행에 넘어갈 수 없어야 한다. 실행문을 직접 만드는 "
                    + "자리가 생겼다 — 관문(SemanticSqlGateway · PhysicalSqlGateway)을 지나게 할 것:\n"
                    + String.join("\n", offenders))
                .isEmpty();
    }

    @Test
    void everyUnshadedPhysicalStatementCarriesAReason() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path file : javaFiles()) {
            String source = Files.readString(file, StandardCharsets.UTF_8);
            int at = 0;
            while ((at = source.indexOf(".unshaped(", at)) >= 0) {
                String call = source.substring(at, Math.min(source.length(), at + 800));
                int end = call.indexOf(");");
                String args = end > 0 ? call.substring(0, end) : call;
                // 근거는 마지막 인자다 — 리터럴이 아니면 판정이 호출 자리 밖으로 미뤄진 것이다.
                if (!args.contains("\"")) {
                    offenders.add(file.getFileName() + ": " + args.replace('\n', ' ').trim());
                }
                at += ".unshaped(".length();
            }
        }
        assertThat(offenders)
                .as("권한 축 밖에 서는 문장은 왜 그런지를 그 자리에 적는다:\n" + String.join("\n", offenders))
                .isEmpty();
    }

    /**
     * 고객 DB 로 문장을 보내는 실행기는 문자열을 받지 않는다.
     *
     * <p>야자 실측기는 자기 {@code Statement} 핸들을 쥐느라 공용 실행기를 안 지난다 — 그래서 타입
     * 잠금이 그쪽에도 따로 걸려 있어야 한다. 문자열 오버로드가 하나라도 서면 관문을 안 지난 문장이
     * 다시 밤마다 도는 길이 열린다.
     */
    @Test
    void executorsTakeStatementsNotStrings() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path file : javaFiles()) {
            if (!EXECUTORS.contains(file.getFileName().toString())) {
                continue;
            }
            String source = Files.readString(file, StandardCharsets.UTF_8);
            var signatures = PUBLIC_SIGNATURE.matcher(source);
            while (signatures.find()) {
                if (SQL_STRING_ARGUMENT.matcher(signatures.group(1)).find()) {
                    offenders.add(file.getFileName() + ": " + signatures.group().replace('\n', ' '));
                }
            }
        }
        assertThat(offenders)
                .as("실행기는 관문을 지난 문장만 받는다 — 문자열 인자가 생겼다:\n"
                    + String.join("\n", offenders))
                .isEmpty();
    }

    /** 고객 DB 까지 문장을 실어 나르는 transport — 실행기 아래에 있어 실행기만 불러야 한다. */
    private static final Set<String> TRANSPORTS = Set.of(
            "ProxyService.java",
            "BigQueryService.java",
            "JdbcTemplateResolver.java");

    /** transport 가 문장을 받는 파라미터 이름 — 실행기 쪽 이름에 BigQuery 의 이름을 더한다. */
    private static final Pattern TRANSPORT_SQL_ARGUMENT =
            Pattern.compile("String\\s+(?:sql|sqlQuery|cleanSql|physicalSql|rawSql)\\b");

    /** 아무 문장이나 받는 핸들을 돌려주는 공개 메서드 — 이것이 공개면 문자열 파라미터가 없어도 같은 길이 열린다. */
    private static final Pattern PUBLIC_RAW_HANDLE =
            Pattern.compile("public\\s+(?:static\\s+)?(?:JdbcTemplate|DataSource|BigQuery)\\s+\\w+\\s*\\(");

    /**
     * transport 의 공개 입구는 문장을 받지 않는다 — 실행기가 실행문 타입으로 잠가도 그 아래 transport 가 문자열을
     * 공개로 받으면, 새 실행 경로는 실행기를 건너 고객 DB 에 닿는다. 스키마 조회·연결 테스트처럼 실행기를 안
     * 지나는 쓰임은 문장을 받지 않는 제 입구를 쓴다.
     */
    @Test
    void transportsTakeNoStatementFromOutsideThePackage() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path file : javaFiles()) {
            if (!TRANSPORTS.contains(file.getFileName().toString())) {
                continue;
            }
            String source = Files.readString(file, StandardCharsets.UTF_8);
            var signatures = PUBLIC_SIGNATURE.matcher(source);
            while (signatures.find()) {
                if (TRANSPORT_SQL_ARGUMENT.matcher(signatures.group(1)).find()) {
                    offenders.add(file.getFileName() + ": " + signatures.group().replace('\n', ' '));
                }
            }
            var handles = PUBLIC_RAW_HANDLE.matcher(source);
            while (handles.find()) {
                offenders.add(file.getFileName() + ": " + handles.group());
            }
        }
        assertThat(offenders)
                .as("transport 는 실행기 밖에서 문장을 받지 않는다 — 공개 입구가 생겼다:\n"
                    + String.join("\n", offenders))
                .isEmpty();
    }

    /**
     * 실행 facade 별 <b>주체 인자의 자리</b>(0-based). 시그니처가 바뀌면 여기도 바뀐다 — 실행 증표가 맨 뒤 인자인 것도 이 자리
     * 번호를 지키려는 것이다: 앞에 끼우면 번호가 밀려 이 검사가 엉뚱한 인자를 보고 조용히 통과한다.
     */
    private static final Map<String, Integer> SUBJECT_ARGUMENT = Map.of(
            "sqlExecutor.execute(", 3,
            "sqlExecutor.streamBounded(", 4,
            "sqlExecutor.executeStreaming(", 3);

    /**
     * 실행기로 가는 호출 중 주체가 리터럴 {@code null} 인 자리가 없다.
     *
     * <p>타입으로 잠글 수 없는 자리라 세는 수밖에 없다 — {@code String} 인자에 {@code null} 을 넣는 것은
     * 컴파일에 걸리지 않는다. 값이 변수면 통과시킨다: 그 변수가 결국 비는지는 여기서 알 수 없고, 그
     * 판정은 담당자를 푸는 자리가 이미 한다. 이 테스트가 잡는 것은 <b>비우기로 한 결정</b>이다.
     */
    @Test
    void everyExecutionCarriesASubject() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path file : javaFiles()) {
            String source = Files.readString(file, StandardCharsets.UTF_8);
            for (Map.Entry<String, Integer> facade : SUBJECT_ARGUMENT.entrySet()) {
                int at = 0;
                while ((at = source.indexOf(facade.getKey(), at)) >= 0) {
                    int open = at + facade.getKey().length() - 1;
                    List<String> args = topLevelArguments(source, open);
                    int index = facade.getValue();
                    if (args.size() > index && "null".equals(args.get(index))) {
                        offenders.add(file.getFileName() + ": " + facade.getKey() + "…"
                                + String.join(", ", args) + ")");
                    }
                    at = open + 1;
                }
            }
        }
        assertThat(offenders)
                .as("실행 주체를 비우면 그 문장이 무엇을 읽을 수 있는지를 전송 경계가 정한다 — "
                    + "요청한 사람이 없으면 담당자를 세운다:\n" + String.join("\n", offenders))
                .isEmpty();
    }

    /** {@code open} 이 가리키는 여는 괄호부터 짝 괄호까지의 인자들 — 중첩 호출·문자열은 건너뛴다. */
    private static List<String> topLevelArguments(String source, int open) {
        List<String> args = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int depth = 0;
        boolean inString = false;
        for (int i = open; i < source.length(); i++) {
            char c = source.charAt(i);
            if (inString) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    inString = false;
                }
                current.append(c);
                continue;
            }
            switch (c) {
                case '"' -> { inString = true; current.append(c); }
                case '(', '[', '{' -> {
                    depth++;
                    if (depth > 1) current.append(c);
                }
                case ')', ']', '}' -> {
                    depth--;
                    if (depth == 0) {
                        args.add(current.toString().trim());
                        return args;
                    }
                    current.append(c);
                }
                case ',' -> {
                    if (depth == 1) {
                        args.add(current.toString().trim());
                        current.setLength(0);
                    } else {
                        current.append(c);
                    }
                }
                default -> current.append(c);
            }
        }
        return args;
    }

    /** 목록이 실물과 어긋나면(파일 rename·삭제) 위 검사가 조용히 헐거워진다 — 그것도 막는다. */
    @Test
    void declaredNamesStillExist() throws IOException {
        List<String> present = javaFiles().stream()
                .map(p -> p.getFileName().toString()).toList();
        assertThat(MAY_CONSTRUCT).allSatisfy(name -> assertThat(present).contains(name));
        assertThat(EXECUTORS).allSatisfy(name -> assertThat(present).contains(name));
    }

    private static List<Path> javaFiles() throws IOException {
        try (Stream<Path> files = Files.walk(MAIN_JAVA)) {
            return files.filter(p -> p.toString().endsWith(".java")).toList();
        }
    }
}
