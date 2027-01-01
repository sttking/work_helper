package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Table;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 한 질의 블록에서 <b>어떤 이름이 무엇을 가리키는가</b>. 스키마를 요구하지 않는다 — 우리 입력은
 * 스키마 없이 들어온다.
 *
 * <p>이게 필요한 이유는 AST 만으로는 안 되기 때문이다: {@code FROM r} 은 CTE 든 실테이블이든
 * 똑같이 {@code Table} 로 파싱되고, 그 구분은 파싱이 아니라 이름 해소의 일이다. 손으로 FROM 을
 * 훑은 소속 판정은 <b>CTE 이름을 실테이블로 오인한다</b>.
 *
 * <p><b>계약</b>
 * <ul>
 *   <li>{@link #sources()} 의 값은 {@link Table}(실소스) 또는 {@link Scope}(CTE·파생 테이블)다.
 *       이 둘을 가르는 것이 이 클래스의 존재 이유다.</li>
 *   <li>{@link #columns()} 는 <b>이 블록에 속한</b> 컬럼만 든다 — 중첩 서브쿼리의 컬럼은 그쪽
 *       scope 에 있다. ⚠️ 상류는 {@code IN (SELECT …)} 안의 컬럼을 바깥 scope 에도 실어 주는데
 *       (같은 컬럼이 두 scope 에 겹쳐 나온다) 그건 따라가지 않았다. 소비자는 어차피 전 scope 를
 *       합치므로 결과가 같고, 겹침은 "이 컬럼이 어느 블록 것인가" 라는 이 클래스의 질문을 흐린다.</li>
 *   <li>{@link #traverse()} 는 <b>자식 먼저</b>, 자신이 마지막이다(상류와 같다).</li>
 * </ul>
 */
public final class Scope {

    private final Expression expression;
    private final Scope parent;
    private final Map<String, Object> sources = new LinkedHashMap<>();
    private final List<Table> tables = new ArrayList<>();
    private final List<Column> columns = new ArrayList<>();
    private final List<Scope> children = new ArrayList<>();

    Scope(Expression expression, Scope parent) {
        this.expression = expression;
        this.parent = parent;
    }

    /** 이 scope 가 걸린 node — {@code Select} 이거나 집합 연산이다. */
    public Expression expression() {
        return expression;
    }

    public Optional<Scope> parent() {
        return Optional.ofNullable(parent);
    }

    /** 한정자 → {@link Table} 또는 {@link Scope}. */
    public Map<String, Object> sources() {
        return Collections.unmodifiableMap(sources);
    }

    /** FROM·JOIN 에 이름으로 등장한 것들. CTE 참조도 여기 들어온다 — 이름은 테이블 자리에 있다. */
    public List<Table> tables() {
        return Collections.unmodifiableList(tables);
    }

    public List<Column> columns() {
        return Collections.unmodifiableList(columns);
    }

    public List<Scope> children() {
        return Collections.unmodifiableList(children);
    }

    /** 자신을 포함한 모든 scope. 자식 먼저, 자신이 마지막. */
    public List<Scope> traverse() {
        List<Scope> found = new ArrayList<>();
        collect(found);
        return found;
    }

    private void collect(List<Scope> into) {
        for (Scope child : children) {
            child.collect(into);
        }
        into.add(this);
    }

    /**
     * 한정자를 이 scope 부터 조상 chain 으로 해소한다.
     *
     * <p>상관 서브쿼리의 바깥 별칭 참조({@code WHERE s.x = a.x} 의 {@code a})는 자기 scope 에
     * 없고 바깥에 있다 — 현재 scope 만 보면 <b>그 별칭이 실테이블로 오인되어 새어 나간다</b>.
     *
     * @return chain 어디에도 없으면 {@code Optional.empty()}. 한정자가 아예 없는 경우와는
     *         호출자가 구분해야 한다(이 메서드는 한정자를 받는다).
     */
    public Optional<Object> resolve(String qualifier) {
        for (Scope at = this; at != null; at = at.parent) {
            Object source = at.sources.get(qualifier);
            if (source != null) {
                return Optional.of(source);
            }
        }
        return Optional.empty();
    }

    /**
     * 이 scope 의 소스가 실테이블 <b>정확히 하나</b>면 그것.
     *
     * <p>무수식 컬럼({@code WHERE dept_cd = …})의 소속은 여기까지만 단정할 수 있다 — 소스가 둘
     * 이상이면 스키마 없이 못 푼다. 조인·다중 소스·CTE/파생이면 {@code empty}.
     */
    public Optional<Table> soleTable() {
        if (sources.size() != 1) {
            return Optional.empty();
        }
        Object only = sources.values().iterator().next();
        return only instanceof Table table ? Optional.of(table) : Optional.empty();
    }

    // ── 조립 (ScopeBuilder 전용) ──────────────────────────────────────

    void addSource(String name, Object source) {
        sources.put(name, source);
    }

    /**
     * 이름이 겹치면 접미를 붙여 <b>둘 다 남긴다</b>({@code t}, {@code t_2}). 덮어쓰면 소스 하나가
     * 조용히 사라지고, 그 테이블을 겨냥한 Access Rule 이 한 자리에만 붙는다.
     *
     * <p>같은 대상을 두 번 등록하는 것(CTE 를 미리 심어 두고 FROM 에서 다시 만나는 경우)은
     * 겹침이 아니다 — 그때는 그대로 둔다.
     */
    void addDistinctSource(String name, Object source) {
        Object existing = sources.get(name);
        if (existing == null || existing == source) {
            sources.put(name, source);
            return;
        }
        for (int suffix = 2; ; suffix++) {
            String candidate = name + "_" + suffix;
            if (!sources.containsKey(candidate)) {
                sources.put(candidate, source);
                return;
            }
        }
    }

    void addTable(Table table) {
        tables.add(table);
    }

    void addColumn(Column column) {
        columns.add(column);
    }

    void addChild(Scope child) {
        children.add(child);
    }
}
