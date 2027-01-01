package com.daquv.quvi.service.sql;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Purpose: invariant — 문장은 Query Guard 판정을 받았거나 판정하지 않는 이유를 그 자리에서 밝힌 증표를 지녀야 고객 DB 로 나간다.
 * 증표는 판정과 면제 둘뿐이고, 판정은 실행기가 아니라 부르는 자리가 한다. 면제 이유는 비우거나 변수로 미루지 않고 그 자리에
 * 문자열로 적는다. 판정한 증표는 판정한 문장(또는 그것을 감싼 문장)과 판정한 DB Source 에만 들어맞고, 들어맞지 않는 증표로는
 * 어느 실행 입구로도 나가지 못한다.
 *
 * Rule: SX-I12
 */
class ExecutionClearanceTest {

    private static final Path MAIN_JAVA = Paths.get("src/main/java");
    private static final String EXEMPTION_CALL = "Exemption.because(";
    /** 문자열 리터럴 하나 이상을 {@code +} 로 이은 것 — 그 밖(변수·메서드 호출·삼항)은 이유를 자리 밖으로 미룬다. */
    private static final Pattern LITERALS_ONLY =
            Pattern.compile("\\s*\"(?:[^\"\\\\]|\\\\.)*\"(?:\\s*\\+\\s*\"(?:[^\"\\\\]|\\\\.)*\")*\\s*");

    private static JavaClasses classes;

    @BeforeAll
    static void importClasses() {
        classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.daquv.quvi");
    }

    @Test
    void onlyAJudgementOrAStatedExemptionClearsAnExecution() {
        classes().that().implement(ExecutionClearance.class)
                .should().haveFullyQualifiedName(QueryGuardGateService.Admission.class.getName())
                .orShould().haveFullyQualifiedName(Exemption.class.getName())
                .as("실행 증표는 Query Guard 판정과 이유를 밝힌 면제 둘뿐이다 — 셋째 구현은 판정을 건너뛰는 이름 없는 길이 된다")
                .check(classes);
    }

    @Test
    void theExecutorLeavesJudgingToTheCaller() {
        // 판정할 문장·단계·실측 범위·차단 표현이 부르는 자리마다 다르다 — 실행기가 판정하면 그 결정이 인자로 옮겨 갈 뿐 동작이 바뀐다.
        noClasses().that().haveFullyQualifiedName(SqlExecutor.class.getName())
                .should().dependOnClassesThat().resideInAPackage("com.daquv.quvi.service.queryguard..")
                .as("SqlExecutor 는 판정하지 않고 증표만 요구한다")
                .check(classes);
    }

    @Test
    void everyExemptionStatesItsReasonAtThatPlace() throws IOException {
        List<String> offenders = new ArrayList<>();
        int calls = 0;
        for (Path file : javaFiles()) {
            String source = Files.readString(file, StandardCharsets.UTF_8);
            int at = 0;
            while ((at = source.indexOf(EXEMPTION_CALL, at)) >= 0) {
                int open = at + EXEMPTION_CALL.length() - 1;
                String argument = soleArgument(source, open);
                if (!file.getFileName().toString().equals("Exemption.java")) {
                    calls++;
                    if (argument == null || !LITERALS_ONLY.matcher(argument).matches()
                            || argument.replaceAll("\"\\s*\\+\\s*\"", "").replace("\"", "").isBlank()) {
                        offenders.add(file.getFileName() + ": " + EXEMPTION_CALL + argument + ")");
                    }
                }
                at = open + 1;
            }
        }
        assertThat(calls).as("면제를 쓰는 자리가 하나도 없으면 이 검사는 아무것도 보지 않는다").isPositive();
        assertThat(offenders)
                .as("면제는 이유를 그 자리에 문자열로 적는다:\n" + String.join("\n", offenders))
                .isEmpty();
    }

    @Test
    void aBlankReasonIsNoExemption() {
        assertThatThrownBy(() -> Exemption.because(" ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Exemption.because(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aJudgementCoversOnlyTheJudgedStatementOnTheJudgedSource() {
        DbSource judgedOn = DbSource.builder().id(1L).dbType(DbType.POSTGRESQL).build();
        DbSource elsewhere = DbSource.builder().id(2L).dbType(DbType.POSTGRESQL).build();
        ExecutableSql judged = ExecutableSqlFixtures.of("SELECT id FROM orders");
        QueryGuardGateService.Admission admission = QueryGuardGateService.admit(null, judged, judgedOn, "user1", null,
                QueryGuardGateService.Stage.BLOCK);

        assertThat(admission.covers(judged, judgedOn)).isTrue();
        assertThat(admission.covers(judged.wrapped("SELECT * FROM (", ") w LIMIT 10"), judgedOn)).isTrue();
        assertThat(admission.covers(ExecutableSqlFixtures.of("SELECT id FROM customers"), judgedOn)).isFalse();
        assertThat(admission.covers(judged, elsewhere)).isFalse();
    }

    @Test
    void aClearanceForAnotherStatementOrSourceLeavesForNoDb() {
        DbSource judgedOn = DbSource.builder().id(1L).dbType(DbType.POSTGRESQL).build();
        DbSource elsewhere = DbSource.builder().id(2L).dbType(DbType.POSTGRESQL).build();
        ExecutableSql judged = ExecutableSqlFixtures.of("SELECT id FROM orders");
        ExecutableSql other = ExecutableSqlFixtures.of("SELECT id FROM customers");
        QueryGuardGateService.Admission admission = QueryGuardGateService.admit(null, judged, judgedOn, "user1", null,
                QueryGuardGateService.Stage.BLOCK);
        JdbcTemplateResolver jdbc = mock(JdbcTemplateResolver.class);
        BigQueryService bigQuery = mock(BigQueryService.class);
        ProxyService proxy = mock(ProxyService.class);
        SqlExecutor executor = new SqlExecutor(jdbc, bigQuery, mock(SalesforceService.class), proxy, null, 0);

        List<Executable> entries = List.of(
                () -> executor.execute(other, judgedOn, "wf", "user1", admission),
                () -> executor.execute(judged, elsewhere, "wf", "user1", admission),
                () -> executor.executeStreaming(other, judgedOn, "wf", "user1", 100, null, admission),
                () -> executor.streamBounded(other, judgedOn, new SqlExecutor.BoundedRead(10), "wf", "user1", null,
                        admission),
                () -> executor.openBigQueryFederationRead(other, judgedOn, admission),
                () -> executor.executeForFederationStreaming(other, judgedOn, "wf", "user1", 100, null, admission));
        for (Executable entry : entries) {
            assertThatThrownBy(entry::execute).isInstanceOf(IllegalStateException.class);
        }
        verifyNoInteractions(jdbc, bigQuery, proxy);
    }

    /** {@code open} 의 괄호 안 전부 — 인자가 하나뿐인 호출이라 쉼표로 가르지 않는다. 짝이 없으면 null. */
    private static String soleArgument(String source, int open) {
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
                continue;
            }
            if (c == '"') {
                inString = true;
            } else if (c == '(') {
                depth++;
            } else if (c == ')' && --depth == 0) {
                return source.substring(open + 1, i);
            }
        }
        return null;
    }

    private static List<Path> javaFiles() throws IOException {
        try (Stream<Path> files = Files.walk(MAIN_JAVA)) {
            return files.filter(p -> p.toString().endsWith(".java")).toList();
        }
    }
}
