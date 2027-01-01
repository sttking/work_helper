package com.daquv.quviagent.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.hibernate.annotations.Immutable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.core.type.filter.AssignableTypeFilter;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * invariant — agent 의 엔티티와 SQL 은 {@code quring_} 로 시작하는 표와, quring 이 quvi-data 와 함께 쓰는 quvi-data 의 표만 건드린다:
 * 사람 표, 2차 인증·복구 코드·로그인 세션·채팅 화면 설정 표와 복구 코드 키를 둔 배포 비밀 표, 사람 소유 custom context 의 표(custom
 * context·긴 글), 첫 기동이 옛 LLM 설정을 한 번 읽는 Semantic Layer version 표. 그 밖의 quvi-data 표는
 * 읽지도 않는다 — 예외는 모두 읽기만 한다: 첫 기동이 Universe 의 id·이름·Assignment Condition 과 옮기지 않는 옛 설정이 있던
 * Universe 의 개수를 한 번 읽는 자리, 계정에 Universe 를 적을 때 그 Universe 가 해체 중인지 잠그며 읽는 자리, 첫 기동이 옛
 * 설정(LLM 설정·채팅 화면 문구는 Universe 설정 표에서, MCP Server 등록은 그 표에서)을 한 번 읽는 자리, 사람의 목록에
 * 서던 예전 대화를 한 번 옮기려고 읽는 자리, 로그인 세션을 열 때 배포 행의 유휴 시간·동시 로그인 한도를 읽는 자리, 기동이 quvi-data 의
 * Conversation Trigger 를 트리거로 한 번 옮기는 자리(그 정의의 긴 글과 마지막 실행 상태 표). 배포 비밀 표도
 * 읽기만 한다. 한 스키마·한 DB 사용자를 나눠 쓰므로
 * DB 권한으로는 막을 수 없어 이 검사가 그 경계의 유일한 장치다.
 *
 * Rule: PID-A1, PID-A5, ACC-A8, PTG-I12, LLM-I27
 */
class QuringTableBoundaryTest {

    // quvi-data 의 Universe 표를 읽는 자리 — 첫 기동이 Universe 를 읽는 곳과, 로그인 세션이 배포 행의 두 칸을 읽는 곳. 읽기만.
    private static final Path UNIVERSE_READER = Paths.get(
            "src/main/java/com/daquv/quviagent/group/QuviUniverses.java");
    // 기동이 quvi-data 의 Conversation Trigger 를 옮기는 자리 — 정의의 긴 글(quvi_text_store)과 마지막 실행 상태 표를 읽기만 한다.
    private static final Path TRIGGER_MOVE = Paths.get("src/main/java/com/daquv/quviagent/trigger/TriggerMove.java");
    private static final Pattern TRIGGER_TABLE = Pattern.compile("(?i)\\bquvi_conversation_trigger\\w*");
    private static final Path LOGIN_TERMS_READER = Paths.get(
            "src/main/java/com/daquv/quviagent/account/LoginTerms.java");
    // 첫 기동이 옛 설정을 한 번 읽는 자리 — 옛 LLM 설정(모델 종류·주소·이름, 허용 목록, 받아쓰기·웹 검색, 호출 정책, 키 파일 경로), 채팅 화면 문구. 읽기만.
    private static final Path LLM_SETTINGS_READER = Paths.get(
            "src/main/java/com/daquv/quviagent/llmsetting/QuviLlmSettings.java");
    private static final Path SCREEN_TEXT_READER = Paths.get(
            "src/main/java/com/daquv/quviagent/screentext/QuviScreenTexts.java");
    private static final Path CHAT_FLOORS_READER = Paths.get(
            "src/main/java/com/daquv/quviagent/settings/QuviChatFloors.java");
    // 계정에 Universe 를 적을 때 그 줄을 잠그며 읽는 엔티티 — @Immutable 이고 저장소에 잠금 조회뿐이다.
    private static final Path UNIVERSE_ROW = Paths.get(
            "src/main/java/com/daquv/quviagent/account/QuviUniverse.java");
    private static final List<Path> UNIVERSE_READERS = List.of(UNIVERSE_READER, LOGIN_TERMS_READER,
            LLM_SETTINGS_READER, SCREEN_TEXT_READER, CHAT_FLOORS_READER, UNIVERSE_ROW);
    // quvi_universe_id 는 토큰의 클레임 이름이라 표가 아니다 — 낱말 경계가 그것을 거른다.
    private static final Pattern UNIVERSE_TABLE = Pattern.compile("(?i)\\bquvi_universe(_config)?\\b");
    private static final Pattern WRITE_WORD = Pattern.compile("(?i)\\b(INSERT|UPDATE|DELETE|MERGE|TRUNCATE|DROP|ALTER)\\b");
    private static final Pattern STRING_LITERAL = Pattern.compile("\"[^\"]*\"");

    // 첫 기동이 예전 대화를 한 번 옮기려고 quvi-data 의 대화 표를 읽는 자리 — 그 표들만, 읽기만.
    private static final Path CONVERSATION_READER = Paths.get(
            "src/main/java/com/daquv/quviagent/store/QuviConversations.java");
    private static final Pattern CONVERSATION_TABLE = Pattern.compile(
            "(?i)\\bquvi_(session|workflow|chat_message|chat_text_store)\\b");

    // 한 번만 도는 보고서 이관이 보고서와 그 Saved SQL 을 읽고 Data Endpoint 행을 쓰는 두 자리 — 읽는 쪽은 읽기만.
    private static final Path REPORT_READER = Paths.get("src/main/java/com/daquv/quviagent/apps/QuviReports.java");
    private static final Path ENDPOINT_WRITER = Paths.get(
            "src/main/java/com/daquv/quviagent/apps/QuviDataEndpoints.java");
    private static final Path ENDPOINT_ROW = Paths.get(
            "src/main/java/com/daquv/quviagent/apps/QuviSavedSqlRow.java");
    private static final Pattern REPORT_TABLE = Pattern.compile(
            "(?i)\\bquvi_(custom_report|report_share_target|report_auto_refresh|dashboard_config|sql_bookmark"
                    + "|data_endpoint_share_target|universe_source)\\b");

    // 첫 기동이 옛 MCP Server 등록을 한 번 읽는 자리 — 그 표 하나만, 읽기만.
    private static final Path MCP_SERVER_READER = Paths.get(
            "src/main/java/com/daquv/quviagent/mcpregistry/QuviMcpServers.java");
    private static final Pattern MCP_SERVER_TABLE = Pattern.compile("(?i)\\bquvi_mcp_server\\b");

    private static final String BASE = "com.daquv.quviagent";
    private static final String PREFIX = "quring_";
    private static final String QUVI_READ_ONLY = "quvi_deployment_secret";
    private static final String QUVI_UNIVERSE = "quvi_universe";
    private static final Set<String> QUVI_SHARED = Set.of("quvi_user", "quvi_user_role", "quvi_role_idp_mapping",
            "quvi_custom_role", "quvi_custom_role_member", "quvi_signup_code", "quvi_agent_custom_context",
            "quvi_text_store", "quvi_layer_version", "quvi_user_second_factor", "quvi_user_recovery_code",
            "quvi_login_session", "quvi_chat_user_setting", "quvi_deployment_secret", "quvi_sql_bookmark");
    // 함께 쓰는 표가 아닌 quvi_ 이름 — quvi-data 의 표.
    private static final Pattern QUVI_TABLE = Pattern.compile("(?i)\\bquvi_(?!(?:"
            + "user|user_role|role_idp_mapping|custom_role|custom_role_member|signup_code|agent_custom_context"
            + "|text_store|layer_version|user_second_factor|user_recovery_code|login_session|chat_user_setting"
            + "|deployment_secret|sql_bookmark)\\b)\\w+");

    @Test
    void everyEntityMapsToAQuringTableOrAQuviTableItShares() throws Exception {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
        List<String> violations = new ArrayList<>();
        int entities = 0;
        for (BeanDefinition def : scanner.findCandidateComponents(BASE)) {
            entities++;
            Class<?> type = Class.forName(def.getBeanClassName());
            Table table = type.getAnnotation(Table.class);
            if (table == null || !(table.name().startsWith(PREFIX) || QUVI_SHARED.contains(table.name())
                    || QUVI_UNIVERSE.equals(table.name()))) {
                violations.add(type.getSimpleName() + " → " + (table == null ? "@Table 없음" : table.name()));
            }
        }
        assertThat(entities).as("검사한 엔티티 수 — 0 이면 이 검사가 아무것도 보지 않은 것").isPositive();
        assertThat(violations).isEmpty();
    }

    @Test
    void onlyTheSixReadersNameQuvisUniversesAndTheyOnlyReadThem() throws Exception {
        List<Path> sources;
        try (Stream<Path> walk = Files.walk(Paths.get("src/main/java"))) {
            sources = walk.filter(p -> p.toString().endsWith(".java")).toList();
        }
        assertThat(sources).as("검사한 소스").containsAll(UNIVERSE_READERS);
        List<String> naming = new ArrayList<>();
        for (Path source : sources) {
            if (UNIVERSE_TABLE.matcher(Files.readString(source)).find()) {
                naming.add(source.getFileName().toString());
            }
        }
        assertThat(naming).containsExactlyInAnyOrder(UNIVERSE_READER.getFileName().toString(),
                LOGIN_TERMS_READER.getFileName().toString(), LLM_SETTINGS_READER.getFileName().toString(),
                SCREEN_TEXT_READER.getFileName().toString(), CHAT_FLOORS_READER.getFileName().toString(),
                UNIVERSE_ROW.getFileName().toString());
        for (Path reader : UNIVERSE_READERS) {
            assertThat(literalsOf(reader)).as(reader + " 가 quvi 의 Universe 를 쓰는 문장")
                    .noneMatch(literal -> WRITE_WORD.matcher(literal).find());
        }
    }

    @Test
    void onlyTheConversationImportNamesQuvisConversationTablesAndItOnlyReadsThem() throws Exception {
        List<Path> sources;
        try (Stream<Path> walk = Files.walk(Paths.get("src/main/java"))) {
            sources = walk.filter(p -> p.toString().endsWith(".java")).toList();
        }
        assertThat(sources).as("검사한 소스").contains(CONVERSATION_READER);
        List<String> naming = new ArrayList<>();
        for (Path source : sources) {
            if (CONVERSATION_TABLE.matcher(Files.readString(source)).find()) {
                naming.add(source.getFileName().toString());
            }
        }
        assertThat(naming).containsExactly(CONVERSATION_READER.getFileName().toString());
        assertThat(literalsOf(CONVERSATION_READER)).as(CONVERSATION_READER + " 가 quvi 의 대화 표를 쓰는 문장")
                .noneMatch(literal -> WRITE_WORD.matcher(literal).find());
    }

    @Test
    void onlyTheTriggerMoveNamesQuvisConversationTriggerTablesAndItOnlyReadsThem() throws Exception {
        List<Path> sources;
        try (Stream<Path> walk = Files.walk(Paths.get("src/main/java"))) {
            sources = walk.filter(p -> p.toString().endsWith(".java")).toList();
        }
        assertThat(sources).as("검사한 소스").contains(TRIGGER_MOVE);
        List<String> naming = new ArrayList<>();
        for (Path source : sources) {
            if (TRIGGER_TABLE.matcher(Files.readString(source)).find()) {
                naming.add(source.getFileName().toString());
            }
        }
        assertThat(naming).containsExactly(TRIGGER_MOVE.getFileName().toString());
        assertThat(literalsOf(TRIGGER_MOVE)).as(TRIGGER_MOVE + " 가 quvi 의 표를 쓰는 문장")
                .noneMatch(literal -> WRITE_WORD.matcher(literal).find());
    }

    @Test
    void onlyTheReportMigrationNamesQuvisReportTablesAndTheReaderOnlyReadsThem() throws Exception {
        List<Path> sources;
        try (Stream<Path> walk = Files.walk(Paths.get("src/main/java"))) {
            sources = walk.filter(p -> p.toString().endsWith(".java")).toList();
        }
        assertThat(sources).as("검사한 소스").contains(REPORT_READER, ENDPOINT_WRITER, ENDPOINT_ROW);
        List<String> naming = new ArrayList<>();
        for (Path source : sources) {
            if (REPORT_TABLE.matcher(Files.readString(source)).find()) {
                naming.add(source.getFileName().toString());
            }
        }
        assertThat(naming).containsExactlyInAnyOrder(REPORT_READER.getFileName().toString(),
                ENDPOINT_WRITER.getFileName().toString(), ENDPOINT_ROW.getFileName().toString());
        assertThat(literalsOf(REPORT_READER)).as(REPORT_READER + " 가 quvi 의 보고서 표를 쓰는 문장")
                .noneMatch(literal -> WRITE_WORD.matcher(literal).find());
    }

    @Test
    void onlyTheMcpServerImportNamesQuvisMcpServerTableAndItOnlyReadsIt() throws Exception {
        List<Path> sources;
        try (Stream<Path> walk = Files.walk(Paths.get("src/main/java"))) {
            sources = walk.filter(p -> p.toString().endsWith(".java")).toList();
        }
        assertThat(sources).as("검사한 소스").contains(MCP_SERVER_READER);
        List<String> naming = new ArrayList<>();
        for (Path source : sources) {
            if (MCP_SERVER_TABLE.matcher(Files.readString(source)).find()) {
                naming.add(source.getFileName().toString());
            }
        }
        assertThat(naming).containsExactly(MCP_SERVER_READER.getFileName().toString());
        assertThat(literalsOf(MCP_SERVER_READER)).as(MCP_SERVER_READER + " 가 quvi 의 MCP Server 표를 쓰는 문장")
                .noneMatch(literal -> WRITE_WORD.matcher(literal).find());
        // 비밀이 든 칸은 읽지 않는다.
        assertThat(literalsOf(MCP_SERVER_READER)).noneMatch(literal -> literal.contains("secret"));
    }

    // 글 상수만 본다 — 주석과 메서드 이름의 낱말은 SQL 이 아니다.
    private static List<String> literalsOf(Path source) throws Exception {
        Matcher literal = STRING_LITERAL.matcher(Files.readString(source));
        List<String> out = new ArrayList<>();
        while (literal.find()) {
            out.add(literal.group());
        }
        return out;
    }

    @Test
    void noQueryNamesAQuviTable() throws Exception {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(AnnotatedBeanDefinition d) {
                return d.getMetadata().isInterface();
            }
        };
        scanner.addIncludeFilter(new AssignableTypeFilter(Repository.class));
        List<String> violations = new ArrayList<>();
        int repositories = 0;
        for (BeanDefinition def : scanner.findCandidateComponents(BASE)) {
            repositories++;
            for (var method : Class.forName(def.getBeanClassName()).getDeclaredMethods()) {
                Query query = method.getAnnotation(Query.class);
                if (query != null && QUVI_TABLE.matcher(query.value()).find()) {
                    violations.add(method.getDeclaringClass().getSimpleName() + "#" + method.getName());
                }
            }
        }
        assertThat(repositories).as("검사한 저장소 수").isPositive();
        assertThat(violations).isEmpty();
    }

    // 복구 코드 키는 quvi-data 가 뽑고 봉인을 옮긴다 — quring 이 그 칸을 쓰면 web_quvi 가 낸 복구 코드가 맞지 않게 된다.
    @Test
    void theDeploymentSecretTableIsOnlyRead() throws Exception {
        assertOnlyRead(QUVI_READ_ONLY, "find");
    }

    @Test
    void theUniverseTableIsOnlyReadUnderItsLock() throws Exception {
        assertOnlyRead(QUVI_UNIVERSE, "lock");
    }

    private static void assertOnlyRead(String tableName, String readPrefix) throws Exception {
        ClassPathScanningCandidateComponentProvider entities = new ClassPathScanningCandidateComponentProvider(false);
        entities.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
        List<Class<?>> mapped = new ArrayList<>();
        for (BeanDefinition def : entities.findCandidateComponents(BASE)) {
            Class<?> type = Class.forName(def.getBeanClassName());
            if (tableName.equals(type.getAnnotation(Table.class).name())) {
                mapped.add(type);
            }
        }
        assertThat(mapped).as(tableName + " 를 가리키는 엔티티").hasSize(1);
        assertThat(mapped.get(0).isAnnotationPresent(Immutable.class)).isTrue();

        ClassPathScanningCandidateComponentProvider repositories = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(AnnotatedBeanDefinition d) {
                return d.getMetadata().isInterface();
            }
        };
        repositories.addIncludeFilter(new AssignableTypeFilter(Repository.class));
        List<String> writes = new ArrayList<>();
        for (BeanDefinition def : repositories.findCandidateComponents(BASE)) {
            Class<?> type = Class.forName(def.getBeanClassName());
            boolean overTable = Arrays.stream(type.getGenericInterfaces()).anyMatch(i -> i.getTypeName()
                    .contains("<" + mapped.get(0).getName() + ","));
            if (!overTable) {
                continue;
            }
            for (var method : type.getDeclaredMethods()) {
                if (!method.isSynthetic() && !method.getName().startsWith(readPrefix)) {
                    writes.add(type.getSimpleName() + "#" + method.getName());
                }
            }
        }
        assertThat(writes).isEmpty();
    }
}
