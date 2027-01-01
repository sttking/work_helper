package com.daquv.quviagent.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * property — agent 체인이 만드는 파생 식별자(PK·index·UNIQUE·시퀀스)는 이름이 표·열에서 기계적으로 유도되고 63자를 넘지 않는다.
 * 위반 = 0. 63 은 지원 DBMS 중 가장 빡빡한 PostgreSQL 의 한계다. 이 체인은 새것이라 소급 면제가 없다.
 *
 * <p>같은 체인은 표를 {@code quring_} 로만 만들고, FK 와 CHECK 를 두지 않는다 — 무결성과 값 집합은 앱이 쥔다.
 *
 * Rule: DL-N1, DL-N2, DL-V1, DL-I5
 */
class AgentIdentifierNamingTest {

    private static final int MAX_LENGTH = 63;
    private static final Path CHANGELOG_ROOT = Paths.get("src/main/resources/db/changelog");
    private static final Pattern ONE_WORD = Pattern.compile("[a-z0-9]+");

    private record Derived(String head, String full) {
    }

    @Test
    void derivedIdentifiersFollowTheNamingRule() throws Exception {
        List<String> violations = new ArrayList<>();
        for (Document doc : documents()) {
            check(doc, "createIndex", violations, el -> expected("idx", el.getAttribute("tableName"), columnChildren(el)));
            check(doc, "addUniqueConstraint", violations,
                    el -> expected("uq", el.getAttribute("tableName"), el.getAttribute("columnNames")));
            check(doc, "addPrimaryKey", violations, el -> expected("pk", el.getAttribute("tableName"), ""));
            NodeList constraints = doc.getElementsByTagName("constraints");
            for (int i = 0; i < constraints.getLength(); i++) {
                Element c = (Element) constraints.item(i);
                if (c.getParentNode() instanceof Element column && column.getParentNode() instanceof Element owner
                        && !owner.getAttribute("tableName").isEmpty()) {
                    report(c.getAttribute("primaryKeyName"), expected("pk", owner.getAttribute("tableName"), ""), violations);
                    report(c.getAttribute("uniqueConstraintName"),
                            expected("uq", owner.getAttribute("tableName"), column.getAttribute("name")), violations);
                }
            }
            NodeList sequences = doc.getElementsByTagName("createSequence");
            for (int i = 0; i < sequences.getLength(); i++) {
                String name = ((Element) sequences.item(i)).getAttribute("sequenceName");
                if (!name.startsWith("seq_quring_") || name.length() > MAX_LENGTH) {
                    violations.add(name + " — seq_{표 이름} 이고 " + MAX_LENGTH + "자 이내여야 한다");
                }
            }
        }
        assertThat(violations).as("식별자 이름이 규칙에서 벗어났다 — {접두}_{표 이름}_{열} (63자 이내)").isEmpty();
    }

    @Test
    void tablesAreQuringAndNoForeignKeyNorCheckExists() throws Exception {
        List<String> violations = new ArrayList<>();
        for (Document doc : documents()) {
            for (String tag : List.of("createTable", "addColumn", "createIndex", "addPrimaryKey", "dropTable")) {
                NodeList nodes = doc.getElementsByTagName(tag);
                for (int i = 0; i < nodes.getLength(); i++) {
                    String table = ((Element) nodes.item(i)).getAttribute("tableName");
                    if (!table.startsWith("quring_")) {
                        violations.add(tag + " " + table);
                    }
                }
            }
            for (String banned : List.of("addForeignKeyConstraint", "addCheckConstraint", "sql", "sqlFile")) {
                if (doc.getElementsByTagName(banned).getLength() > 0) {
                    violations.add(banned + " 는 이 체인에 두지 않는다");
                }
            }
            NodeList constraints = doc.getElementsByTagName("constraints");
            for (int i = 0; i < constraints.getLength(); i++) {
                Element c = (Element) constraints.item(i);
                if (!c.getAttribute("foreignKeyName").isEmpty() || !c.getAttribute("referencedTableName").isEmpty()) {
                    violations.add("인라인 FK " + c.getAttribute("foreignKeyName"));
                }
            }
        }
        assertThat(violations).isEmpty();
    }

    @Test
    void overCapNameAcceptsOnlyAOneWordColumnPartAfterTheFullTableName() {
        String table = "quring_" + "t".repeat(30);
        Derived overCap = expected("idx", table, "first_column_id, second_column_id");

        assertThat(check("idx_" + table + "_lookup", overCap)).isEmpty();
        assertThat(check("idx_" + table + "_first_lookup", overCap)).as("열 부분이 두 낱말").isNotEmpty();
        assertThat(check("idx_quring_" + "t".repeat(10) + "_first_column_id", overCap)).as("표 이름을 줄였다")
                .isNotEmpty();
        assertThat(check(overCap.full(), overCap)).as("계산한 이름 그대로는 63자 초과").isNotEmpty();
        assertThat(check("idx_" + table + "_lookup", expected("idx", table, "col_id"))).as("63자 이내면 줄이지 않는다")
                .isNotEmpty();
    }

    @Test
    void scopeIsNotEmpty() throws Exception {
        assertThat(documents()).as("agent 체인의 changelog 파일").isNotEmpty();
    }

    private interface Expectation {
        Derived of(Element element);
    }

    private static void check(Document doc, String tag, List<String> out, Expectation exp) {
        NodeList nodes = doc.getElementsByTagName(tag);
        for (int i = 0; i < nodes.getLength(); i++) {
            Element el = (Element) nodes.item(i);
            String actual = !el.getAttribute("indexName").isEmpty() ? el.getAttribute("indexName")
                    : el.getAttribute("constraintName");
            report(actual, exp.of(el), out);
        }
    }

    private static void report(String actual, Derived want, List<String> out) {
        if (actual == null || actual.isEmpty()) {
            return;
        }
        out.addAll(check(actual, want));
    }

    private static List<String> check(String actual, Derived want) {
        List<String> out = new ArrayList<>();
        if (actual.equals(want.full())) {
            if (actual.length() > MAX_LENGTH) {
                out.add(actual + " — " + actual.length() + "자 (한계 " + MAX_LENGTH + ") — 열 부분을 한 낱말로 줄인다");
            }
        } else if (!isShortenedForCap(actual, want)) {
            out.add(actual + " → " + want.full());
        }
        return out;
    }

    // 계산한 이름이 63자를 넘을 때만: 표 이름까지는 그대로 두고 열 부분만 한 낱말로 줄인 이름.
    private static boolean isShortenedForCap(String actual, Derived want) {
        if (want.full().length() <= MAX_LENGTH || want.full().equals(want.head())) {
            return false;
        }
        String head = want.head() + "_";
        return actual.length() <= MAX_LENGTH && actual.startsWith(head)
                && ONE_WORD.matcher(actual.substring(head.length())).matches();
    }

    private static Derived expected(String prefix, String table, String columns) {
        String head = prefix + "_" + table;
        String normalized = columns.replaceAll("\\s", "").replace(',', '_');
        return new Derived(head, normalized.isEmpty() ? head : head + "_" + normalized);
    }

    private static String columnChildren(Element index) {
        NodeList columns = index.getElementsByTagName("column");
        List<String> names = new ArrayList<>();
        for (int i = 0; i < columns.getLength(); i++) {
            names.add(((Element) columns.item(i)).getAttribute("name"));
        }
        return String.join("_", names);
    }

    private static List<Document> documents() throws Exception {
        assertThat(CHANGELOG_ROOT).as("changelog 루트 — 테스트 작업 디렉터리가 모듈 루트여야 한다").exists();
        List<Document> docs = new ArrayList<>();
        try (Stream<Path> files = Files.walk(CHANGELOG_ROOT)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".xml")).toList()) {
                docs.add(DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file.toFile()));
            }
        }
        return docs;
    }
}
