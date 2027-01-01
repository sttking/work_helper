package com.daquv.quvi;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — v2.6.10 이후 changeset 이 만드는 DB 식별자는 이름이 테이블·컬럼에서
 * 기계적으로 유도되어야 하고 63자를 넘지 않아야 한다. 정량 invariant: 위반 = 0.
 *
 * <p>63 은 지원 DBMS 중 가장 빡빡한 PostgreSQL 의 한계다(MySQL 64 / Oracle 19c·MSSQL 128).
 * 30자는 Oracle 11g·12.1 얘기이지 이 프로젝트 타깃이 아니다 — 길다는 이유로 줄이지 말 것.
 *
 * <p>컷오프를 두는 이유: 배포된 changeset 은 checksum 때문에 수정할 수 없어 소급 적용이
 * 불가능하다. 기존 위반은 별도 릴리스에서 <b>rename changeset 을 새로 추가</b>해 갚으며,
 * 그 rename 이 만드는 새 이름은 이 테스트가 검사한다.
 *
 * Rule: DL-N1, DL-N2
 */
class IdentifierNamingConventionTest {

    /** 이 version <b>이상</b>의 디렉터리부터 검사. 낮추려면 그 version 의 위반을 먼저 없애야 한다. */
    private static final String ENFORCED_FROM = "2.6.10";

    private static final int MAX_LENGTH = 63;

    // 배포된 changeset 이 옛 이름으로 지우는 index 를, 그 changeset 이 다시 돌 수 있게 같은 이름으로 되살린다.
    // 새 이름을 주면 지우는 문장이 그 index 를 못 찾아 멈춘다.
    private static final Set<String> RESTORED_UNDER_DEPLOYED_NAME = Set.of("idx_quvi_workflow_status_start");
    // 배포된 changeset 이 규칙을 어기고 지은 이름 — 고칠 수 없어 뒤 version 의 rename changeset 이 갚았다.
    // 여기에 더하는 이름은 그 rename 이 같이 들어와야 한다.
    private static final Set<String> REPAID_BY_RENAME = Set.of("pk_quvi_yaja_pool_generation_db_connection_id");
    private static final Path CHANGELOG_ROOT = Paths.get("src/main/resources/db/changelog");
    private static final Pattern VERSION_DIR = Pattern.compile("^v(\\d+(?:\\.\\d+)*)$");
    private static final Pattern ONE_WORD = Pattern.compile("[a-z0-9]+");

    @Test
    void newIdentifiers_areDerivableFromTableAndColumns() throws Exception {
        List<String> violations = new ArrayList<>();

        for (Path file : enforcedChangelogFiles()) {
            Document doc = DocumentBuilderFactory.newInstance()
                    .newDocumentBuilder().parse(file.toFile());
            check(doc, "createIndex", violations, el ->
                    expected("idx", el.getAttribute("tableName"), columnChildren(el)));
            check(doc, "addForeignKeyConstraint", violations, el ->
                    expected("fk", el.getAttribute("baseTableName"), el.getAttribute("baseColumnNames")));
            check(doc, "addUniqueConstraint", violations, el ->
                    expected("uq", el.getAttribute("tableName"), el.getAttribute("columnNames")));
            check(doc, "addPrimaryKey", violations, el ->
                    expected("pk", el.getAttribute("tableName"), ""));
            checkInlineConstraints(doc, violations);
        }

        assertThat(violations)
                .as("식별자 이름이 규칙에서 벗어났다 — {접두}_{테이블명}_{컬럼} (63자 이내)")
                .isEmpty();
    }

    /** 시퀀스는 컬럼이 없어 테이블명만으로 정해진다: seq_{테이블명}. */
    @Test
    void newSequences_areNamedAfterTheirTable() throws Exception {
        List<String> violations = new ArrayList<>();

        for (Path file : enforcedChangelogFiles()) {
            Document doc = DocumentBuilderFactory.newInstance()
                    .newDocumentBuilder().parse(file.toFile());
            NodeList nodes = doc.getElementsByTagName("createSequence");
            for (int i = 0; i < nodes.getLength(); i++) {
                String name = ((Element) nodes.item(i)).getAttribute("sequenceName");
                if (name.isEmpty()) continue;
                if (!name.startsWith("seq_")) {
                    violations.add(name + " — seq_{테이블명} 이어야 한다");
                } else if (name.length() > MAX_LENGTH) {
                    violations.add(name + " — " + name.length() + "자 (한계 " + MAX_LENGTH + ")");
                }
            }
        }

        assertThat(violations).as("시퀀스 이름이 규칙에서 벗어났다").isEmpty();
    }

    @Test
    void overCapName_acceptsOnlyAOneWordColumnPartAfterTheFullTableName() {
        String table = "quvi_" + "t".repeat(40);
        Derived overCap = expected("idx", table, "first_column_id, second_column_id");
        Derived withinCap = expected("idx", table, "col_id");

        assertThat(violations("idx_" + table + "_lookup", overCap)).isEmpty();
        assertThat(violations("idx_" + table + "_first_lookup", overCap)).as("컬럼 부분이 두 단어").isNotEmpty();
        assertThat(violations("idx_quvi_" + "t".repeat(20) + "_first_column_id", overCap)).as("테이블명을 줄였다").isNotEmpty();
        assertThat(violations("idx_" + table + "_" + "x".repeat(20), overCap)).as("줄여도 63자 초과").isNotEmpty();
        assertThat(violations("idx_" + table + "_lookup", withinCap)).as("63자 이내면 줄이지 않는다").isNotEmpty();
        assertThat(violations(overCap.full(), overCap)).as("계산한 이름 그대로는 63자 초과").isNotEmpty();
    }

    private static List<String> violations(String actual, Derived want) {
        List<String> out = new ArrayList<>();
        report(actual, want, out);
        return out;
    }

    private interface Expectation {
        Derived of(Element element);
    }

    private static void check(Document doc, String tag, List<String> out, Expectation exp) {
        NodeList nodes = doc.getElementsByTagName(tag);
        for (int i = 0; i < nodes.getLength(); i++) {
            Element el = (Element) nodes.item(i);
            String actual = firstNonEmpty(el.getAttribute("indexName"), el.getAttribute("constraintName"));
            if (actual == null) continue;
            report(actual, exp.of(el), out);
        }
    }

    // createTable·addColumn 의 column 안에 선언한 제약은 위 standalone 태그로 잡히지 않는다.
    private static void checkInlineConstraints(Document doc, List<String> out) {
        NodeList nodes = doc.getElementsByTagName("constraints");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element constraints = (Element) nodes.item(i);
            if (!(constraints.getParentNode() instanceof Element column)
                    || !(column.getParentNode() instanceof Element owner)) continue;
            String table = owner.getAttribute("tableName");
            if (table.isEmpty()) continue;
            String columnName = column.getAttribute("name");
            report(constraints.getAttribute("primaryKeyName"), expected("pk", table, ""), out);
            report(constraints.getAttribute("uniqueConstraintName"), expected("uq", table, columnName), out);
            report(constraints.getAttribute("foreignKeyName"), expected("fk", table, columnName), out);
        }
    }

    private static void report(String actual, Derived want, List<String> out) {
        if (actual == null || actual.isEmpty() || RESTORED_UNDER_DEPLOYED_NAME.contains(actual)
                || REPAID_BY_RENAME.contains(actual)) return;
        if (actual.equals(want.full())) {
            if (actual.length() > MAX_LENGTH) {
                out.add(actual + " — " + actual.length() + "자 (한계 " + MAX_LENGTH + ") — 컬럼 부분을 한 단어로 줄인다");
            }
        } else if (!isShortenedForCap(actual, want)) {
            out.add(actual + " → " + want.full());
        }
    }

    // 계산한 이름이 63자를 넘을 때만: 테이블명까지는 그대로 두고 컬럼 부분만 한 단어로 줄인 이름.
    private static boolean isShortenedForCap(String actual, Derived want) {
        if (want.full().length() <= MAX_LENGTH || want.full().equals(want.head())) return false;
        String head = want.head() + "_";
        return actual.length() <= MAX_LENGTH && actual.startsWith(head)
                && ONE_WORD.matcher(actual.substring(head.length())).matches();
    }

    /** head = {접두}_{테이블명} — 줄일 때도 남아야 하는 부분. */
    private record Derived(String head, String full) {}

    private static Derived expected(String prefix, String table, String columns) {
        String head = prefix + "_" + table;
        String normalized = columns.replaceAll("\\s", "").replace(',', '_');
        return new Derived(head, normalized.isEmpty() ? head : head + "_" + normalized);
    }

    private static String columnChildren(Element index) {
        NodeList columns = index.getElementsByTagName("column");
        StringBuilder joined = new StringBuilder();
        for (int i = 0; i < columns.getLength(); i++) {
            String name = ((Element) columns.item(i)).getAttribute("name");
            if (name.isEmpty()) continue;
            if (joined.length() > 0) joined.append('_');
            joined.append(name);
        }
        return joined.toString();
    }

    private static String firstNonEmpty(String... candidates) {
        for (String c : candidates) {
            if (c != null && !c.isEmpty()) return c;
        }
        return null;
    }

    private static List<Path> enforcedChangelogFiles() throws Exception {
        assertThat(CHANGELOG_ROOT).as("changelog 루트 — 테스트 작업 디렉터리가 모듈 루트여야 한다").exists();
        List<Path> files = new ArrayList<>();
        try (Stream<Path> dirs = Files.list(CHANGELOG_ROOT)) {
            for (Path dir : dirs.filter(Files::isDirectory).toList()) {
                Matcher m = VERSION_DIR.matcher(dir.getFileName().toString());
                if (!m.matches() || compare(m.group(1), ENFORCED_FROM) < 0) continue;
                try (Stream<Path> xml = Files.list(dir)) {
                    xml.filter(p -> p.toString().endsWith(".xml")).forEach(files::add);
                }
            }
        }
        files.sort(Comparator.comparing(Path::toString));
        return files;
    }

    /** "2.10.0" > "2.9.0" — 사전순 비교는 두 자리 version 에서 뒤집힌다. */
    private static int compare(String left, String right) {
        String[] a = left.split("\\.");
        String[] b = right.split("\\.");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int x = i < a.length ? Integer.parseInt(a[i]) : 0;
            int y = i < b.length ? Integer.parseInt(b[i]) : 0;
            if (x != y) return Integer.compare(x, y);
        }
        return 0;
    }

    /** 컷오프 자체가 조용히 무력화되지 않도록 — 대상 파일이 0개면 위 두 테스트는 항상 통과한다. */
    @Test
    void enforcementScope_isNotEmpty() throws Exception {
        assertThat(enforcedChangelogFiles())
                .as("v" + ENFORCED_FROM + " 이상 changelog 파일")
                .isNotEmpty();
    }
}
