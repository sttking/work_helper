package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Anonymous;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.Where;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 이식 중 흔들리기 쉬운 계약 넷을 잠근다. 넷 다 <b>깨져도 컴파일은 되고
 * 테스트도 대부분 통과하는</b> 종류라, 잠그지 않으면 소비자 이관 단계에서야 드러난다.
 */
@DisplayName("sqlast 계약")
class SqlAstContractTest {

    private static Expression parse(String sql) {
        return SqlAst.parseOne(sql, Dialect.of("postgres"));
    }

    @Test
    @DisplayName("`t.*` 에 이름을 물으면 null 이다 — 그 자리엔 이름이 없다")
    void qualifiedStarHasNoName() {
        Select select = (Select) parse("SELECT t.* FROM t");
        Column star = (Column) select.projections().get(0);

        // 주 자식이 별표인데 식별자로 단정하면 이름을 묻는 소비자가 이 자리에서 터진다.
        assertThat(star.identifier()).isNull();
        assertThat(star.name()).isNull();
        assertThat(star.qualifier()).isEqualTo("t");
    }

    @Test
    @DisplayName("같은 구조의 두 트리는 서로 다른 객체여도 같다")
    void equalityIsStructural() {
        Expression left = parse("SELECT a FROM t WHERE b = 1");
        Expression right = parse("SELECT a FROM t WHERE b = 1");

        assertThat(left).isNotSameAs(right).isEqualTo(right);
        assertThat(left.hashCode()).isEqualTo(right.hashCode());
        assertThat(parse("SELECT a FROM t WHERE b = 2")).isNotEqualTo(left);
    }

    @Test
    @DisplayName("set(key, null) 은 값을 null 로 두는 게 아니라 키를 지운다")
    void settingNullRemovesTheKey() {
        Select select = (Select) parse("SELECT a FROM t WHERE b = 1");
        assertThat(select.args()).containsKey("where");

        select.set("where", null);

        assertThat(select.args()).doesNotContainKey("where");
        // 키가 남아 있으면 이 동등성이 깨진다 — "WHERE 없음" 과 "WHERE 가 null" 이 갈린다.
        assertThat(select).isEqualTo(parse("SELECT a FROM t"));
    }

    @Test
    @DisplayName("copy 는 깊은 복사다 — 사본을 고쳐도 원본이 움직이지 않는다")
    void copyIsDeep() {
        Expression original = parse("SELECT a FROM t WHERE b = 1");
        Expression clone = original.copy();

        ((Select) clone).where().set("this", null);

        assertThat(clone).isNotEqualTo(original);
        assertThat(original.find(Where.class)).isPresent();
    }

    @Test
    @DisplayName("이식되지 않은 방언은 근사로 떨어지지 않고 거절된다")
    void unportedDialectIsRefusedNotApproximated() {
        assertThatThrownBy(() -> Dialect.of("informix"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("informix");
        assertThat(Dialect.supports("postgres")).isTrue();
    }

    @Test
    @DisplayName("토큰은 원문 오프셋을 들고 있다 — 재작성을 텍스트 span 편집으로 내릴 수 있게")
    void tokensCarrySourceOffsets() {
        String sql = "SELECT a FROM my_table";
        List<Token> tokens = Dialect.of("postgres").tokenizer(sql).tokenize();

        Token table = tokens.stream()
                .filter(token -> token.text().equals("my_table"))
                .findFirst()
                .orElseThrow();

        assertThat(sql.substring(table.start(), table.end())).isEqualTo("my_table");
    }

    @Test
    @DisplayName("인용 여부가 살아남는다 — 잃으면 재생성이 대소문자를 접는다")
    void quotingSurvives() {
        Select select = (Select) parse("SELECT \"Mixed\", plain FROM t");
        List<Identifier> identifiers = select.findAll(Identifier.class);

        assertThat(identifiers).extracting(Identifier::name, Identifier::quoted)
                .contains(Tuple.tuple("Mixed", true), Tuple.tuple("plain", false));
    }

    @Test
    @DisplayName("한정자는 오른쪽부터 채운다 — 스키마 없이 해석하는 유일한 규약")
    void qualifiersFillFromTheRight() {
        Select select = (Select) parse("SELECT s.t.c FROM x");
        Column column = (Column) select.projections().get(0);

        assertThat(column.name()).isEqualTo("c");
        assertThat(column.qualifier()).isEqualTo("t");
        assertThat(((Identifier) column.node("db")).name()).isEqualTo("s");
    }

    @Test
    @DisplayName("모르는 문법은 조용히 다르게 읽히지 않고 멈춘다")
    void unknownGrammarStopsRatherThanGuessing() {
        assertThatThrownBy(() -> parse("SELECT * FROM t FINAL TABLE (INSERT INTO x VALUES (1))"))
                .isInstanceOf(ParseException.class);
    }

    @Test
    @DisplayName("깊이 중첩된 문장은 StackOverflowError 가 아니라 ParseException 으로 거절된다")
    void deeplyNestedStatementIsRefusedAsUnreadable() throws Throwable {
        onFixedStack(SqlAstContractTest::nestingIsRefusedButAShallowOneParses);
    }

    private static void nestingIsRefusedButAShallowOneParses() {
        // 괄호 · NOT · 단항 마이너스 · 서브쿼리 · FROM 괄호 — 재귀가 도는 길마다 한도에 걸려야 한다.
        String parens = "SELECT " + "(".repeat(5000) + "1" + ")".repeat(5000);
        String nots = "SELECT 1 WHERE " + "NOT ".repeat(5000) + "a";
        String negs = "SELECT " + "-".repeat(5000) + "1";
        String subqueries = "SELECT 1 FROM " + "(SELECT 1 FROM ".repeat(5000) + "t" + ")".repeat(5000);
        String sources = "SELECT 1 FROM " + "(".repeat(5000) + "t" + ")".repeat(5000);

        for (String sql : List.of(parens, nots, negs, subqueries, sources)) {
            assertThatThrownBy(() -> parse(sql)).isInstanceOf(ParseException.class);
        }
        assertThat(parse("SELECT " + "(".repeat(30) + "1" + ")".repeat(30))).isInstanceOf(Select.class);
    }

    @Test
    @DisplayName("길게 이어 쓴 AND·OR·연산자도 StackOverflowError 가 아니라 ParseException 으로 거절된다")
    void longOperatorChainIsRefusedAsUnreadable() throws Throwable {
        onFixedStack(SqlAstContractTest::chainsAreRefusedButAShortOneRenders);
    }

    private static void chainsAreRefusedButAShortOneRenders() {
        // 이항 연산은 루프로 읽혀 중첩 한도에 걸리지 않는데, 트리는 항 수만큼 깊어져 생성·순회가 넘어진다.
        String ors = "SELECT 1 FROM t WHERE " + chain("a = 0", " OR a = 0", 5000);
        String ands = "SELECT 1 FROM t WHERE " + chain("a = 0", " AND a = 0", 5000);
        String concats = "SELECT " + chain("a", " || a", 5000);
        String sums = "SELECT " + chain("a", " + a", 5000);
        // 괄호마다 짧은 사슬 — 사슬 하나의 길이가 아니라 합친 깊이가 한도여야 한다.
        String nestedChains = "SELECT 1 WHERE " + "(".repeat(90) + "a" + (chain("", " OR a", 50) + ")").repeat(90);

        for (String sql : List.of(ors, ands, concats, sums, nestedChains)) {
            assertThatThrownBy(() -> parse(sql)).isInstanceOf(ParseException.class);
        }
        Expression accepted = parse("SELECT 1 FROM t WHERE " + chain("a = 0", " OR a = 0", 200));
        assertThat(accepted.sql(Dialect.of("postgres"))).endsWith("OR a = 0");
    }

    private static String chain(String first, String next, int terms) {
        return first + next.repeat(terms - 1);
    }

    // 한도 바로 아래까지 재귀하는 파싱·생성(받아들인 200항 사슬을 다시 쓰기 등)은 스택이 수백 KB 든다. 클래스가 동시에 도는 동안 JUnit 작업 스레드는 기다리는 자리
    // 위에 다른 테스트를 얹어 돌려 남은 스택이 그때그때 달라, 그 위에서 돌면 가끔 StackOverflowError 로 떨어진다 — 정한 크기의
    // 스택에서 돌려 결과를 실행 순서와 떼어 낸다.
    private static void onFixedStack(Runnable body) throws Throwable {
        Throwable[] failure = new Throwable[1];
        Thread thread = new Thread(null, () -> {
            try {
                body.run();
            } catch (Throwable t) {
                failure[0] = t;
            }
        }, "sqlast-chain", 4L * 1024 * 1024);
        thread.start();
        thread.join();
        if (failure[0] != null) {
            throw failure[0];
        }
    }

    @Test
    @DisplayName("replaceWith 는 같은 모양의 다른 node 가 아니라 바로 그 node 를 갈아 끼운다")
    void replaceWithFindsTheSlotByIdentity() {
        Expression inList = ((Select) parse("SELECT a FROM t")).projections().get(0);
        Expression target = ((Select) parse("SELECT a FROM t")).projections().get(0);
        Expression replacement = ((Select) parse("SELECT b FROM t")).projections().get(0);
        // 앞 키의 목록에 target 과 구조만 같은 node 를 둔다 — 구조 동등성으로 자리를 찾으면 그 목록에서 멈춘다.
        Anonymous parent = new Anonymous();
        parent.set("this", "f");
        parent.set("expressions", List.of(inList));
        parent.set("default", target);
        assertThat(inList).isNotSameAs(target).isEqualTo(target);

        target.replaceWith(replacement);

        assertThat(parent.node("default")).isSameAs(replacement);
        assertThat(parent.list("expressions")).singleElement().isSameAs(inList);
    }

    @Test
    @DisplayName("FROM 의 테이블이 이름·스키마와 별칭을 갈라 든다")
    void tableCarriesNameSchemaAndAlias() {
        Select select = (Select) parse("SELECT 1 FROM sales.orders AS o");
        Table table = (Table) select.from().node("this");

        assertThat(table.name()).isEqualTo("orders");
        assertThat(((Identifier) table.node("db")).name()).isEqualTo("sales");
        assertThat(table.aliasName()).isEqualTo("o");
    }
}
