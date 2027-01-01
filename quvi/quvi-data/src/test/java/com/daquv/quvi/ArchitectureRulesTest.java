package com.daquv.quvi;

import com.tngtech.archunit.core.domain.JavaAnnotation;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import liquibase.change.custom.CustomTaskChange;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

/**
 * Purpose: invariant — `CLAUDE.md Coding Conventions` 의 핵심 룰을 ArchUnit 으로 빌드 시점에
 *          자동 잠금 (`mvn test` 시 매번 실행). 사람이 코드 리뷰에서 놓쳐도 ArchUnit 이 잡음.
 *          잠그는 규칙:
 *            (1) **DriverManager 직접 사용 금지** — 사용자 DbSource 는 반드시 `JdbcTemplateResolver`
 *                / `BigQueryService` / `ProxyService` 경유 (CLAUDE.md DB compat 정책).
 *            (2) **service 패키지에서 DriverManager import 금지** — (1) 의 좀 더 좁은 강제.
 *            (3) **필드 `@Autowired` 금지** — `@RequiredArgsConstructor` 생성자 주입 강제
 *                (CLAUDE.md DI rule).
 *            (4) **controller 패키지 클래스 = `@RestController` 필수** — 일관된 응답 형식 보장.
 *            (5) **Controller → Repository 직접 접근 금지** — 레이어링 강제 (Controller → Service
 *                → Repository).
 *            (6) **`SqlTypes.JSON` 금지** — PostgreSQL jsonb 전용이라 Oracle/MySQL 비호환. 대신
 *                `text_store` 패턴 (CLAUDE.md Long text/binary fields). custom ArchCondition 으로
 *                `@JdbcTypeCode(SqlTypes.JSON)` 필드 잡음.
 *            (7) **Swagger/OpenAPI 어노테이션 금지** — `@Tag`, `@Operation` 등. CLAUDE.md 의
 *                "Swagger 미사용" 정책 직접 잠금.
 *            (8) **`System.out` / `System.err` 금지** — `@Slf4j` 로깅 강제 (4-layer trace 와 통합되도록).
 *            (9) **`DbBrowseService` 자체 커서 금지** — 실행은 `SqlExecutor.streamBounded` 위임.
 *                직접 열면 dialect 별 server-side cursor 셋업이 빠지는데 코드 모양은 streaming 그대로라
 *                리뷰에서 안 보인다.
 *          한 룰 위반이 prod 에 새면 CLAUDE.md 컨벤션 자체가 무력화 — 본 테스트가 *컨벤션의
 *          런타임 잠금* 역할.
 */
class ArchitectureRulesTest {

    private static JavaClasses classes;

    @BeforeAll
    static void importClasses() {
        classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.daquv.quvi");
    }

    // ── DriverManager 금지 ──────────────────────────────────────────

    /**
     * 사용자 DbSource 는 반드시 JdbcTemplateResolver / BigQueryService / ProxyService를 경유해야 합니다.
     * DriverManager.getConnection() 직접 사용을 금지합니다.
     */
    @Test
    void noDirectDriverManagerUsage() {
        ArchRule rule = noClasses()
                .that().resideInAPackage("com.daquv.quvi..")
                .should().accessClassesThat().haveFullyQualifiedName("java.sql.DriverManager")
                .as("사용자 DB 접근은 JdbcTemplateResolver/BigQueryService/ProxyService를 사용해야 합니다. " +
                        "DriverManager 직접 사용 금지.");

        rule.check(classes);
    }

    /**
     * service 패키지에서 java.sql.DriverManager import 금지.
     */
    @Test
    void serviceLayerMustNotImportDriverManager() {
        ArchRule rule = noClasses()
                .that().resideInAPackage("com.daquv.quvi.service..")
                .should().dependOnClassesThat().haveFullyQualifiedName("java.sql.DriverManager")
                .as("service 패키지에서 DriverManager 직접 의존 금지. " +
                        "JdbcTemplateResolver를 통해 Connection을 획득하세요.");

        rule.check(classes);
    }

    // ── @Autowired 필드 주입 금지 ───────────────────────────────────

    /**
     * 필드에 @Autowired 사용 금지. @RequiredArgsConstructor 생성자 주입을 사용합니다.
     */
    @Test
    void noFieldInjectionWithAutowired() {
        ArchRule rule = noFields()
                .should().beAnnotatedWith("org.springframework.beans.factory.annotation.Autowired")
                .as("필드 @Autowired 금지. @RequiredArgsConstructor 생성자 주입을 사용하세요.");

        rule.check(classes);
    }

    // ── Controller 룰 ───────────────────────────────────────────────

    /**
     * controller 패키지의 모든 클래스는 @RestController 어노테이션을 가져야 합니다.
     */
    @Test
    void controllersMustBeAnnotatedWithRestController() {
        ArchRule rule = classes()
                .that().resideInAPackage("com.daquv.quvi.controller..")
                .should().beAnnotatedWith("org.springframework.web.bind.annotation.RestController")
                .as("controller 패키지의 클래스는 @RestController 어노테이션이 필수입니다.");

        rule.check(classes);
    }

    /**
     * controller 패키지에서 repository 패키지 직접 접근 금지.
     * Controller → Service → Repository 레이어링을 준수합니다.
     */
    @Test
    void controllersMustNotAccessRepositories() {
        ArchRule rule = noClasses()
                .that().resideInAPackage("com.daquv.quvi.controller..")
                .should().dependOnClassesThat().resideInAPackage("com.daquv.quvi.repository..")
                .as("Controller에서 Repository 직접 접근 금지. Service를 경유하세요.");

        rule.check(classes);
    }

    // ── SqlTypes.JSON 사용 금지 ─────────────────────────────────────

    /**
     * SqlTypes.JSON 사용 금지. PostgreSQL jsonb 전용이므로 Oracle/MySQL 비호환.
     * CLOB/JSON 필드는 SqlTypes.LONG32VARCHAR를 사용합니다.
     */
    @Test
    void noSqlTypesJsonUsage() {
        ArchRule rule = noClasses()
                .that().resideInAPackage("com.daquv.quvi..")
                .should(containFieldsWithJdbcTypeCodeJson())
                .as("SqlTypes.JSON 사용 금지. SqlTypes.LONG32VARCHAR를 사용하세요.");

        rule.check(classes);
    }

    // ── Swagger 어노테이션 금지 ─────────────────────────────────────

    /**
     * Swagger/OpenAPI 어노테이션 사용 금지 (@Tag, @Operation 등).
     */
    @Test
    void noSwaggerAnnotations() {
        ArchRule rule = noClasses()
                .that().resideInAPackage("com.daquv.quvi..")
                .should().dependOnClassesThat().resideInAPackage("io.swagger..")
                .as("Swagger/OpenAPI 어노테이션 사용 금지.");

        rule.check(classes);
    }

    // ── System.out / System.err 금지 ────────────────────────────────

    /**
     * System.out / System.err 사용 금지. @Slf4j 로깅을 사용합니다.
     *
     * <p>예외 없음. 과거에는 {@code com.daquv.quvi.tui.client..} 가 면제였다 — 터미널 client JVM 은
     * CLI 그 자체라 stdout/stderr 가 정상 path 였고 slf4j 로 라우팅하면 logback console appender 와
     * 충돌해 ANSI 가 깨졌기 때문. socket TUI client 은퇴로 그 패키지가
     * 사라지면서 **면제 자체가 없어졌고, 규칙은 그만큼 강해졌다** — 이제 quvi 안 어디에도 직접
     * stdout 출력이 없다.
     */
    @Test
    void noSystemOutOrErr() {
        ArchRule rule = noClasses()
                .that().resideInAPackage("com.daquv.quvi..")
                .should().getField(System.class, "out")
                .orShould().getField(System.class, "err")
                .as("System.out/System.err 사용 금지. @Slf4j 로깅을 사용하세요.");

        rule.check(classes);
    }

    // ── DbBrowseService 는 SQL 을 만들고 실행하지 않는다 ─────────────

    /**
     * chat DB 탐색(미리보기·컬럼 통계·SQL 편집기·내려받기)은 실행을 {@code SqlExecutor} 에 맡겨야 한다.
     * 직접 커서를 열면 bounded-heap 을 실제로 만드는 dialect 셋업(PostgreSQL {@code autoCommit=false},
     * MySQL {@code fetchSize=MIN_VALUE})이 빠지는데, 행을 sink 로 흘리는 코드 모양은 그대로라 <b>리뷰에서
     * 보이지 않는다</b> — 드라이버가 결과를 통째로 버퍼링해도 겉보기 구조는 streaming 이다.
     *
     * <p>이 룰을 전체 service 패키지로 넓히지 않는 이유: Query Guard 수집기·introspection 전략·federation
     * substrate 는 사용자 테이블 페이지가 아니라 메타데이터/내부 DB 를 읽어 성격이 다르다.
     *
     * <p>incident 2026-07-30: export 경로가 자체 JDBC 루프를 만들어 PG/MySQL 에서 10만 행이 드라이버에
     * 통째로 적재됐다.
     */
    @Test
    void dbBrowseMustDelegateExecutionToSqlExecutor() {
        ArchRule rule = noClasses()
                .that().haveSimpleName("DbBrowseService")
                .should().dependOnClassesThat().haveFullyQualifiedName("java.sql.PreparedStatement")
                .orShould().dependOnClassesThat()
                        .haveFullyQualifiedName("org.springframework.jdbc.core.JdbcTemplate")
                .orShould().dependOnClassesThat()
                        .haveFullyQualifiedName("com.daquv.quvi.service.sql.JdbcTemplateResolver")
                .orShould().dependOnClassesThat()
                        .haveFullyQualifiedName("com.daquv.quvi.service.sql.BigQueryService")
                .as("DbBrowseService 는 SQL 조립만 하고 실행은 SqlExecutor.streamBounded 에 위임해야 합니다 "
                        + "(자체 커서를 열면 dialect 별 server-side cursor 셋업이 빠집니다).");

        rule.check(classes);
    }

    // ── 대소문자 변환은 Locale.ROOT ─────────────────────────────────

    /**
     * 인자 없는 {@code toLowerCase()}/{@code toUpperCase()} 는 JVM 기본 locale 로 접는다 — tr/az 에서 {@code i} 가
     * {@code İ} 가 되어 {@code SELECT}·{@code LIMIT} 이 키워드 집합에서 빠지고 tool 이름·enum 이름 비교가 어긋난다.
     * 배포 image 가 locale 을 고정하지 않아 고객이 JVM 을 띄운 host 에서만 드러난다.
     */
    @Test
    void caseFoldingNamesLocaleRoot() {
        ArchRule rule = noClasses()
                .should().callMethod(String.class, "toLowerCase")
                .orShould().callMethod(String.class, "toUpperCase")
                .as("인자 없는 toLowerCase()/toUpperCase() 금지 — toLowerCase(Locale.ROOT) 를 쓰세요.");

        rule.check(classes);
    }

    // ── Custom ArchConditions ───────────────────────────────────────

    private static ArchCondition<JavaClass> containFieldsWithJdbcTypeCodeJson() {
        return new ArchCondition<>("contain fields with @JdbcTypeCode(SqlTypes.JSON)") {
            @Override
            public void check(JavaClass clazz, ConditionEvents events) {
                for (JavaField field : clazz.getFields()) {
                    for (JavaAnnotation<JavaField> annotation : field.getAnnotations()) {
                        if (!annotation.getRawType().getName()
                                .equals("org.hibernate.annotations.JdbcTypeCode")) {
                            continue;
                        }
                        Map<String, Object> props = annotation.getProperties();
                        Object value = props.get("value");
                        if (value instanceof Integer && (int) value == SqlTypes.JSON) {
                            events.add(SimpleConditionEvent.satisfied(clazz,
                                    String.format("%s uses @JdbcTypeCode(SqlTypes.JSON)", field.getFullName())));
                        }
                    }
                }
            }
        };
    }


    // ── UTF-8 바이트 예산 계산 사본 금지 ─────────────────────────────

    /**
     * 컬럼 폭(VARCHAR n) 을 지키는 바이트 계산은 {@code util.Utf8Text} 한 곳에만 둔다. 사본이
     * 생기면 한쪽만 고쳐지고(실제로 그렇게 갈렸다) 문자 수로 재는 사본이 Oracle 배포에서만 터진다.
     */
    @Test
    void utf8ByteBudgetLivesOnlyInUtf8Text() {
        ArchRule rule = noMethods()
                .that().haveName("charUtf8Bytes")
                .should().beDeclaredInClassesThat().resideOutsideOfPackage("com.daquv.quvi.util..")
                .as("UTF-8 바이트 계산 사본 금지 — Utf8Text 를 쓰세요.");

        rule.check(classes);
    }


    // ── sqlast 는 quvi domain 에 의존하지 않는다 ──────────────────────

    /**
     * {@code sqlast}(토크나이저·파서·AST) 는 자족 레이어다 — {@code llm} 과 같은 성격이라
     * 나중에 별도 모듈로 떼어낼 수 있어야 하고, diff harness 가 스프링 컨텍스트 없이 돌아야 한다.
     * domain 타입 하나가 들어오면 둘 다 막히는데, 코드 모양으로는 안 보인다.
     */
    @Test
    void sqlAstDependsOnNothingInQuvi() {
        ArchRule rule = noClasses()
                .that().resideInAPackage("com.daquv.quvi.sqlast..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.daquv.quvi.entity..", "com.daquv.quvi.service..", "com.daquv.quvi.dto..",
                        "com.daquv.quvi.repository..", "com.daquv.quvi.client..",
                        "com.daquv.quvi.controller..", "com.daquv.quvi.config..",
                        "com.daquv.quvi.util..", "com.daquv.quvi.agent..")
                .as("sqlast 는 quvi domain 코드를 import 하지 않는다 — 자족 레이어여야 한다.");

        rule.check(classes);
    }

    // ── fileextract 도 quvi domain 에 의존하지 않는다 ──────────────────

    /**
     * {@code fileextract} 는 자족 레이어다 — 소비자가 런타임 첨부만이 아니라 작업 공간 파일 읽기이기도 해서,
     * 어느 한쪽 domain 타입이 들어오면 다른 쪽에서 못 쓰게 된다. 그 순간에는 컴파일이 되므로
     * 두 번째 소비자를 붙일 때까지 안 보인다.
     */
    @Test
    void fileExtractDependsOnNothingInQuvi() {
        ArchRule rule = noClasses()
                .that().resideInAPackage("com.daquv.quvi.fileextract..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.daquv.quvi.entity..", "com.daquv.quvi.service..", "com.daquv.quvi.dto..",
                        "com.daquv.quvi.repository..", "com.daquv.quvi.client..",
                        "com.daquv.quvi.controller..", "com.daquv.quvi.config..",
                        "com.daquv.quvi.util..", "com.daquv.quvi.agent..")
                .as("fileextract 는 quvi domain 코드를 import 하지 않는다 — 자족 레이어여야 한다.");

        rule.check(classes);
    }

    // ── changeset 의 이행과 기동 이행은 package 로 갈린다 ──────────────────

    /**
     * 한 번 도는 것(changeset 의 customChange)과 매 기동 도는 것(Spring bean)이 한 package 에 섞이면 이름으로
     * 가를 수 없다. changeset 이 FQCN 으로 부르는 쪽은 옮길 수 없으므로, 기동 이행이 {@code migration.boot} 로 간다.
     */
    @Test
    void changesetMigrationsAndStartupMigrationsLiveInSeparatePackages() {
        classes()
                .that().resideInAPackage("com.daquv.quvi.migration..")
                .and().areTopLevelClasses()
                .and().doNotHaveSimpleName("package-info")
                .should(liveInRootPackageExactlyWhenCustomTaskChange())
                .as("changeset 이 부르는 customChange 는 com.daquv.quvi.migration 에, "
                        + "기동 때 도는 이행은 com.daquv.quvi.migration.boot 에 둔다.")
                .check(classes);
    }

    // 상위 타입을 묻되 reflect 로 묻는다 — import 설정상 liquibase 는 stub 이라 implement(...) 가 아무것도 못 고른다.
    private static ArchCondition<JavaClass> liveInRootPackageExactlyWhenCustomTaskChange() {
        return new ArchCondition<>("live in com.daquv.quvi.migration exactly when implementing CustomTaskChange") {
            @Override
            public void check(JavaClass clazz, ConditionEvents events) {
                boolean inRoot = clazz.getPackageName().equals("com.daquv.quvi.migration");
                boolean customChange = CustomTaskChange.class.isAssignableFrom(clazz.reflect());
                events.add(new SimpleConditionEvent(clazz, inRoot == customChange,
                        clazz.getName() + (customChange ? " is a customChange" : " is not a customChange")
                                + " in " + clazz.getPackageName()));
            }
        };
    }
}
