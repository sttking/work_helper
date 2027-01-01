package com.daquv.quvi;

import com.daquv.quvi.fixture.AppliedChangelog;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Purpose: boundary — Liquibase master changelog 실행 가능성 검증.
 *          신규 배포 시 발생할 수 있는 SQL 문법 오류를 빌드 시점에 차단 — H2 PostgreSQL
 *          호환 모드 빈 DB 에서 *모든 changeset* 을 처음부터 실행.
 *          vendor-neutral SQL 정책 + 신규 changeset 검증 게이트의
 *          코드 레벨 잠금.
 *
 *          의도된 비대칭: v1.0.x 의 `failOnError="false"` changeset 은 H2 에서 실패할 수 있으나
 *          이미 배포된 상태라 수정 불가 → 본 테스트는 해당 에러를 허용 (Liquibase 의 native
 *          failOnError 처리에 위임). 새 changeset 추가 시 본 테스트가 빨강이면 SQL 자체가
 *          잘못된 신호 — 배포 전 차단.
 *
 * Rule: DL-I2, DL-I3, DL-I5, DL-I16, MDV-A7, MDV-I7
 */
class LiquibaseChangelogTest {

    /**
     * ⚠️ {@link AppliedChangelog} 는 결과 스키마를 캐시한다 — changelog 가 그대로면 이 테스트는
     * 되살린 스키마를 볼 뿐 changeset 을 실행하지 않는다. 실제 실행은 지문이 바뀐 실행,
     * 즉 <b>changeset 을 추가·수정한 사람의 빌드</b>에서 일어난다. 게이트가 서는 자리가 거기다.
     */
    @Test
    void allChangesets_shouldExecuteOnPostgreSQLCompatibleH2() {
        // 적용 자체가 단언이다. AppliedChangelog 가 JVM 당 한 번만 만들고 결과를 기억하므로,
        // 다른 테스트가 먼저 촉발했더라도 실패는 여기서 그대로 다시 던져진다.
        assertThatCode(() -> AppliedChangelog.open().close())
                .describedAs("Liquibase changelog should execute without errors on PostgreSQL-compatible H2")
                .doesNotThrowAnyException();
    }

    /**
     * Purpose: property — 디스크의 모든 changelog 는 master 에서 도달 가능해야 하고, include 가
     * 가리키는 파일은 모두 실재해야 한다.
     *
     * <p>include 가 빠진 changeset 파일은 <b>조용히 죽는다</b>. 파일은 저장소에 있고 리뷰에도
     * 보이지만 아무도 실행하지 않으므로, 그 테이블·컬럼이 없는 채로 뒤의 changeset 이 그것을
     * 건드리다 터진다 — 그때 나오는 에러는 "테이블 없음"이라 원인이 include 누락이라는 단서가
     * 어디에도 없다. {@link #allChangesets_shouldExecuteOnPostgreSQLCompatibleH2} 는 이걸 잡지
     * 못한다: 실행되지 않은 changeset 은 실패할 수도 없기 때문이다.
     */
    @Test
    void everyChangelogFile_isReachableFromMaster() throws Exception {
        Path resources = Paths.get("src/main/resources");
        Path root = resources.resolve("db/changelog");
        assertThat(Files.isDirectory(root)).as("changelog dir present (cwd=quvi module)").isTrue();

        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(false);

        Set<String> reachable = new LinkedHashSet<>();
        List<String> dangling = new ArrayList<>();
        Deque<String> pending = new ArrayDeque<>();
        pending.add("db/changelog/db.changelog-master.xml");
        while (!pending.isEmpty()) {
            String rel = pending.poll();
            if (!reachable.add(rel)) continue;
            Path file = resources.resolve(rel);
            if (!Files.exists(file)) {
                dangling.add(rel);
                continue;
            }
            NodeList includes = dbf.newDocumentBuilder().parse(file.toFile())
                    .getElementsByTagName("include");
            for (int i = 0; i < includes.getLength(); i++) {
                pending.add(((Element) includes.item(i)).getAttribute("file"));
            }
        }

        List<String> orphans = new ArrayList<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path xml : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".xml"))::iterator) {
                String rel = resources.relativize(xml).toString().replace('\\', '/');
                if (!reachable.contains(rel)) orphans.add(rel);
            }
        }

        assertThat(dangling)
                .as("include 가 가리키는 파일이 없다")
                .isEmpty();
        assertThat(orphans)
                .as("파일은 있는데 master 에서 도달할 수 없다 — include 누락이라 영원히 실행되지 않는다")
                .isEmpty();
    }

    /**
     * Purpose: property — DB FK 생성 토글. FK 를 만드는 changeset 은 모두
     * {@code context="with-fk"} 를 선언해야 단일 스위치(LIQUIBASE_CONTEXTS=no-fk)로 일괄 끌 수
     * 있다(DB FK 금지 배포 = 은행권). {@code addForeignKeyConstraint} 와 {@code <constraints
     * references=...>} 양쪽을 본다 — 후자는 현재 0건이지만 규칙이 열려 있으면 인라인 FK 하나가
     * 토글 밖으로 샌다.
     */
    @Test
    void everyForeignKeyChangeset_declaresWithFkContext() throws Exception {
        List<String> violations = new ArrayList<>();
        forEachChangeSet((xml, cs) -> {
            if (!createsForeignKey(cs)) return;
            String ctx = cs.getAttribute("context");
            if (!ctx.contains("with-fk")) {
                violations.add(xml.getFileName() + " :: changeSet id=" + cs.getAttribute("id")
                        + " (context=\"" + ctx + "\")");
            }
        });
        assertThat(violations)
                .as("FK 생성 changeset 은 context=\"with-fk\" 필수")
                .isEmpty();
    }

    /**
     * Purpose: invariant — changelog 를 끝까지 적용한 schema 의 FK 는 지우거나 비우는 delete rule
     * (CASCADE·SET NULL·SET DEFAULT)이 하나도 없다. 삭제와 참조 정리는 app 이 하고 DB FK 는 순서 위반만 잡는다.
     * H2 는 NO ACTION 을 RESTRICT 로 보고하므로 그 둘은 같게 본다 — 실 DBMS 의 엄밀한 NO ACTION 검사는
     * {@code ChangelogApplyIT}.
     */
    @Test
    void noAppliedForeignKey_deletesOrNullsChildren() throws Exception {
        List<String> offenders = new ArrayList<>();
        try (Connection conn = AppliedChangelog.open();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT CONSTRAINT_NAME, DELETE_RULE FROM INFORMATION_SCHEMA.REFERENTIAL_CONSTRAINTS "
                   + "WHERE DELETE_RULE IN ('CASCADE', 'SET NULL', 'SET DEFAULT')");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                offenders.add(rs.getString("CONSTRAINT_NAME") + " (" + rs.getString("DELETE_RULE") + ")");
            }
        }
        assertThat(offenders).as("자식을 지우거나 비우는 delete rule 의 FK").isEmpty();
    }

    /**
     * Purpose: property — no-fk 배포에서 FK <b>삭제</b> changeset 이 터지지 않아야 한다.
     * 그 배포엔 FK 가 애초에 만들어지지 않았으므로 drop 은 없는 제약을 지운다 — context 로 함께
     * 꺼지거나 precondition 이 존재를 확인해야 한다.
     *
     * <p>⚠️ {@code failOnError="false"} 는 안전 조건이 <b>아니다</b>. PostgreSQL 은 에러가 나면
     * 트랜잭션 전체를 abort 하므로 Liquibase 가 그 changeset 을 "무시"해도 적용이 거기서 끝난다.
     * 실제 PG 에 no-fk 로 적용해 확인했다(2026-08-26: {@code constraint "fk_code_value_mapping" of
     * relation "quvi_code_value" does not exist}). H2 는 이걸 통과시켜서, 예전의 H2 기반 no-fk
     * 전량 재적용 검사는 false-green 이었다.
     *
     * <p>왜 실DB 가 아니라 정적 검사인가: 재적용은 dialect 당 ~100초인데 그게 잡아내는 규칙은
     * 이 한 줄이다. 실행이 가르쳐 준 규칙은 정적 검사로 옮기고 실행은 끈다.
     */
    @Test
    void everyForeignKeyDrop_isSafeWithoutFks() throws Exception {
        List<String> violations = new ArrayList<>();
        forEachChangeSet((xml, cs) -> {
            boolean drops = cs.getElementsByTagName("dropForeignKeyConstraint").getLength() > 0
                    || cs.getElementsByTagName("dropAllForeignKeyConstraints").getLength() > 0;
            if (!drops || LEGACY_UNGUARDED_FK_DROPS.contains(cs.getAttribute("id"))) return;
            boolean safe = cs.getAttribute("context").contains("with-fk")
                    || cs.getElementsByTagName("preConditions").getLength() > 0;
            if (!safe) {
                violations.add(xml.getFileName() + " :: changeSet id=" + cs.getAttribute("id"));
            }
        });
        assertThat(violations)
                .as("no-fk 배포엔 FK 가 없다 — FK 삭제 changeset 은 context=\"with-fk\" 로 함께 꺼지거나"
                        + " precondition 으로 존재를 확인해야 한다 (failOnError 는 PG 에서 안 통한다)")
                .isEmpty();
    }

    /**
     * 이미 배포돼 수정할 수 없는 v1.0.8 의 무가드 FK drop. 면제지 무해가 아니다 — no-fk 로 적용하면
     * PostgreSQL 이 여기서 멈춘다. 신규 changeset 이 이 목록에 붙어선 안 된다.
     */
    private static final Set<String> LEGACY_UNGUARDED_FK_DROPS = Set.of(
            "v1.0.8-code-mapping-drop-fk-seed-group",
            "v1.0.8-code-value-drop-fk");

    /**
     * Purpose: invariant — changeset 은 실패를 무시하지 않는다. 재실행 안전은 precondition 이 "이미 됐나"를
     * 묻는 것으로 얻지, {@code failOnError="false"} 로 얻지 않는다.
     *
     * <p>precondition 위에 얹은 {@code failOnError="false"} 도 막는다 — 멱등은 precondition 이 이미 지키므로
     * 그 플래그가 더하는 건 권한 부족 같은 진짜 실패를 삼키는 것뿐이고, 다음 changeset 은 어긋난 스키마 위에서 돈다.
     */
    @Test
    void newChangesets_neverIgnoreFailure() throws Exception {
        List<String> violations = new ArrayList<>();
        forEachChangeSet((xml, cs) -> {
            if (!"false".equalsIgnoreCase(cs.getAttribute("failOnError"))) return;
            if (xml.getParent().getFileName().toString().startsWith("v1.0.")
                    || LEGACY_FAIL_ON_ERROR_FALSE.contains(cs.getAttribute("id"))) return;
            violations.add(xml.getFileName() + " :: changeSet id=" + cs.getAttribute("id"));
        });
        assertThat(violations)
                .as("failOnError=\"false\" 는 쓰지 않는다 — <preConditions onFail=\"MARK_RAN\"> 로 멱등을 지킨다")
                .isEmpty();
    }

    /**
     * v1.0.x 밖에서 이미 배포돼 수정할 수 없는 {@code failOnError="false"}. 면제지 무해가 아니다 — 신규
     * changeset 이 이 목록에 붙어선 안 된다.
     *
     * <p>v1.9.0 의 FK 삭제가 삼켜져도 같은 파일의 다음 changeset 이 user_id 컬럼을 지우므로 FK 가 홀로 남지는
     * 않는다 — 컬럼 삭제가 FK 를 함께 지우거나, 지우지 못하는 DBMS 에선 그 changeset 이 실패로 드러난다.
     */
    private static final Set<String> LEGACY_FAIL_ON_ERROR_FALSE = Set.of(
            "v1.9.0-drop-fk_quvi_api_key_user");

    /**
     * Purpose: invariant — 스키마를 바꾸지 않고 행만 고치는 changeset 은 새로 만들지 않는다. 배포된 행의
     * 일회성 보정은 기동 시 보정({@code com.daquv.quvi.migration})이 맡는다.
     *
     * <p>이미 배포된 changeset 은 고칠 수 없어 그대로 둔다 — 기준선 {@link #LAST_VERSION_WITH_DATA_CHANGESETS}
     * 이하 버전 디렉터리는 보지 않는다. 컬럼 추가처럼 스키마 변경과 한 changeset 에 든 backfill 은 스키마
     * 변경이 있으므로 걸리지 않는다.
     */
    @Test
    void newChangesets_neverCorrectDataWithoutChangingSchema() throws Exception {
        List<String> violations = new ArrayList<>();
        forEachChangeSet((xml, cs) -> {
            if (compareVersions(xml.getParent().getFileName().toString().substring(1),
                    LAST_VERSION_WITH_DATA_CHANGESETS) <= 0) return;
            if (changesData(cs) && !changesSchema(cs)) {
                violations.add(xml.getFileName() + " :: changeSet id=" + cs.getAttribute("id"));
            }
        });
        assertThat(violations)
                .as("스키마 변경 없이 행만 고치는 changeset 은 쓰지 않는다 — 일회성 data 보정은 기동 시 보정으로")
                .isEmpty();
    }

    /** 이 버전 이하의 디렉터리는 배포돼 수정할 수 없다. 새 규칙은 그 뒤 버전에만 건다. */
    private static final String LAST_VERSION_WITH_DATA_CHANGESETS = "2.18.2";

    // customChange 도 행 보정으로 센다 — Java 로 돌아 스키마를 바꾸는지 겉으로 알 수 없고, 한 changeset 으로
    // dialect 를 다 적지 못하는 스키마 변경은 changeset 이 아니라 application 몫이다. 이걸 schema 로 세면
    // customChange 하나만 든 행 보정 changeset 이 이 게이트를 그대로 지나간다.
    private static final Set<String> DATA_TAGS =
            Set.of("update", "delete", "insert", "loadData", "loadUpdateData", "customChange");

    private static final Set<String> NEITHER_DATA_NOR_SCHEMA_TAGS =
            Set.of("preConditions", "rollback", "comment", "validCheckSum");

    private static final Pattern DML_STATEMENT = Pattern.compile("^\\s*(UPDATE|DELETE|INSERT|MERGE)\\b",
            Pattern.CASE_INSENSITIVE);

    private static boolean changesData(Element cs) {
        return directChildren(cs).anyMatch(e -> DATA_TAGS.contains(e.getTagName()) || isDmlSql(e));
    }

    private static boolean changesSchema(Element cs) {
        return directChildren(cs).anyMatch(e -> !DATA_TAGS.contains(e.getTagName()) && !isDmlSql(e)
                && !NEITHER_DATA_NOR_SCHEMA_TAGS.contains(e.getTagName()));
    }

    private static boolean isDmlSql(Element e) {
        return e.getTagName().equals("sql") && DML_STATEMENT.matcher(e.getTextContent()).find();
    }

    private static Stream<Element> directChildren(Element parent) {
        List<Element> children = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e) children.add(e);
        }
        return children.stream();
    }

    private static int compareVersions(String a, String b) {
        String[] x = a.split("\\.");
        String[] y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int cmp = Integer.compare(i < x.length ? Integer.parseInt(x[i]) : 0,
                    i < y.length ? Integer.parseInt(y[i]) : 0);
            if (cmp != 0) return cmp;
        }
        return 0;
    }

    private static boolean createsForeignKey(Element cs) {
        if (cs.getElementsByTagName("addForeignKeyConstraint").getLength() > 0) return true;
        NodeList constraints = cs.getElementsByTagName("constraints");
        for (int i = 0; i < constraints.getLength(); i++) {
            if (!((Element) constraints.item(i)).getAttribute("references").isEmpty()) return true;
        }
        return false;
    }

    private static void forEachChangeSet(BiConsumer<Path, Element> visitor) throws Exception {
        Path root = Paths.get("src/main/resources/db/changelog");
        assertThat(Files.isDirectory(root)).as("changelog dir present (cwd=quvi module)").isTrue();

        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(false);
        try (Stream<Path> files = Files.walk(root)) {
            for (Path xml : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".xml"))::iterator) {
                NodeList changeSets = dbf.newDocumentBuilder().parse(xml.toFile())
                        .getElementsByTagName("changeSet");
                for (int i = 0; i < changeSets.getLength(); i++) {
                    visitor.accept(xml, (Element) changeSets.item(i));
                }
            }
        }
    }
}
