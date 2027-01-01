package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Paren;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * AST node. 자식은 이름→값 맵(<i>args</i>)에 들고, 값은 {@code Expression} · {@code List<Expression>}
 * · 문자열 · 불리언 중 하나다.
 *
 * <p><b>인자 키는 상류 sqlglot 과 같은 이름을 쓴다</b>(주 자식은 {@code "this"}). 취향이 아니라
 * 이식 기간 내내 두 구현을 같은 입력으로 대조해야 하기 때문이다 — 키가 다르면 덤프 비교가
 * 매핑 표를 하나 더 낳는다.
 *
 * <p><b>계약</b>
 * <ul>
 *   <li>{@link #equals}는 <b>구조 동등성</b>이다(클래스 동일 + args 동일). 참조 동일이 아니다.
 *       {@code match_expressions} 가 이것 하나에 얹혀 있다.</li>
 *   <li>{@link #set}에 {@code null} 을 주면 <b>키를 지운다</b>. 상류는 null 값을 남기지만,
 *       그러면 {@code equals} 가 "없음" 과 "null 있음" 을 다르게 봐서 같은 트리가 안 같아진다.</li>
 *   <li>가변이다. 공유해서 고치지 말고 {@link #copy()} 를 쓴다.</li>
 * </ul>
 */
public abstract class Expression {

    private final Map<String, Object> args = new LinkedHashMap<>();
    private Expression parent;
    private int start = -1;
    private int end = -1;
    // 단항 + 를 node 가 아니라 표시로 두는 이유: node 로 두면 WL 지문의 node 수와 인접이 달라져
    // 보정된 임계가 조용히 어긋난다.
    private boolean unaryPlus;

    /** node 이름. 클래스 이름과 같고, 덤프·핑거프린트 라벨의 알파벳이 된다. */
    public String kind() {
        return getClass().getSimpleName();
    }

    public Map<String, Object> args() {
        return Collections.unmodifiableMap(args);
    }

    public Expression parent() {
        return parent;
    }

    /**
     * 이 node 가 차지한 원문 구간 {@code [start, end)}. 재작성을 <b>텍스트 span 편집</b>으로
     * 내리는 근거다 — 이것이 있으면 고칠 자리만 바꾸고 나머지 원문은 글자 하나 건드리지 않는다.
     *
     * <p><b>구조 동등성에 들어가지 않는다.</b> args 가 아니라 필드라 {@link #equals} 가 보지
     * 않는다 — 같은 질의를 다르게 띄어 쓴 두 트리는 같아야 하고, {@code match_expressions} 가
     * 그 성질에 얹혀 있다.
     *
     * @return 구간을 모르면 {@code -1} (직접 조립한 node 가 그렇다)
     */
    public int start() {
        return start;
    }

    public int end() {
        return end;
    }

    public boolean hasSpan() {
        return start >= 0 && end >= start;
    }

    void span(int start, int end) {
        this.start = start;
        this.end = end;
    }

    /**
     * 원문에서 이 node 앞에 단항 {@code +} 가 붙어 있었나 — 값은 그대로지만 컬럼을 감싸면
     * 옵티마이저를 막는다. span 처럼 <b>구조 동등성에 들어가지 않는다.</b>
     */
    public boolean unaryPlus() {
        return unaryPlus;
    }

    void markUnaryPlus() {
        this.unaryPlus = true;
    }

    public Object arg(String key) {
        return args.get(key);
    }

    public Expression node(String key) {
        return (Expression) args.get(key);
    }

    @SuppressWarnings("unchecked")
    public List<Expression> list(String key) {
        Object value = args.get(key);
        return value == null ? List.of() : (List<Expression>) value;
    }

    public String string(String key) {
        Object value = args.get(key);
        return value == null ? null : value.toString();
    }

    public boolean flag(String key) {
        return Boolean.TRUE.equals(args.get(key));
    }

    /** {@code null} 은 키 삭제다 — 클래스doc 의 계약. */
    public Expression set(String key, Object value) {
        if (value == null) {
            args.remove(key);
            return this;
        }
        args.put(key, value);
        adopt(value);
        return this;
    }

    private void adopt(Object value) {
        if (value instanceof Expression child) {
            child.parent = this;
        } else if (value instanceof List<?> children) {
            for (Object child : children) {
                adopt(child);
            }
        }
    }

    /**
     * args 값 중 {@code Expression} 인 것을 선언 순서대로.
     *
     * <p>⛔ <b>String 인 {@code this}(함수 이름 등)를 자식으로 승격하지 말 것.</b> 야자 게이트의
     * WL 지문이 이 트리의 node 수와 인접을 그대로 센다 — 자식이 늘면 아무것도 실패하지 않고
     * 유사도 점수만 달라지고, 그 점수 위에 보정된 연결별 임계가 조용히 어긋난다.
     */
    public List<Expression> children() {
        List<Expression> found = new ArrayList<>();
        for (Object value : args.values()) {
            if (value instanceof Expression child) {
                found.add(child);
            } else if (value instanceof List<?> children) {
                for (Object child : children) {
                    if (child instanceof Expression node) {
                        found.add(node);
                    }
                }
            }
        }
        return found;
    }

    /** 자신을 포함한 전위 순회. */
    public List<Expression> walk() {
        List<Expression> found = new ArrayList<>();
        collect(found);
        return found;
    }

    private void collect(List<Expression> into) {
        into.add(this);
        for (Expression child : children()) {
            child.collect(into);
        }
    }

    public <T extends Expression> List<T> findAll(Class<T> type) {
        List<T> found = new ArrayList<>();
        for (Expression node : walk()) {
            if (type.isInstance(node)) {
                found.add(type.cast(node));
            }
        }
        return found;
    }

    public <T extends Expression> Optional<T> find(Class<T> type) {
        for (Expression node : walk()) {
            if (type.isInstance(node)) {
                return Optional.of(type.cast(node));
            }
        }
        return Optional.empty();
    }

    /** 조상 중 처음 나오는 {@code type}. 자신은 보지 않는다. */
    public <T extends Expression> Optional<T> findAncestor(Class<T> type) {
        for (Expression at = parent; at != null; at = at.parent) {
            if (type.isInstance(at)) {
                return Optional.of(type.cast(at));
            }
        }
        return Optional.empty();
    }

    /** 괄호를 모두 벗긴 안쪽 식, 괄호가 아니면 자신(상류의 {@code unnest}). 안이 빈 괄호면 {@code null}. */
    public Expression unnest() {
        Expression current = this;
        while (current instanceof Paren paren) {
            current = paren.node("this");
        }
        return current;
    }

    /**
     * 부모의 args 안에서 이 node 를 {@code replacement} 로 갈아 끼운다.
     *
     * <p>정규화처럼 <b>트리를 제자리에서 고치는</b> 경로가 쓴다. 루트에는 부모가 없으므로
     * 호출자가 반환값을 받아 루트 자체를 갈아야 한다.
     *
     * @return {@code replacement}. 부모가 없으면 아무 것도 하지 않고 그대로 돌려준다
     */
    public Expression replaceWith(Expression replacement) {
        if (parent == null || replacement == null) {
            return replacement;
        }
        for (Map.Entry<String, Object> entry : parent.args.entrySet()) {
            if (entry.getValue() == this) {
                parent.set(entry.getKey(), replacement);
                return replacement;
            }
            // contains 로 찾지 말 것 — equals 가 구조 동등성이라, 앞선 목록에 같은 모양의 다른 node 가
            // 있으면 그 목록을 그대로 다시 만들고 진짜 자리는 건너뛴다.
            if (entry.getValue() instanceof List<?> items && items.stream().anyMatch(item -> item == this)) {
                // 목록을 제자리에서 고치지 않고 새로 만든다 — 파서가 넣은 목록 중에는 불변인
                // 것이 있어서, 제자리 수정은 그 자리에서만 터진다.
                List<Object> replaced = new ArrayList<>(items.size());
                for (Object item : items) {
                    replaced.add(item == this ? replacement : item);
                }
                parent.set(entry.getKey(), replaced);
                return replacement;
            }
        }
        return replacement;
    }

    public Expression copy() {
        Expression clone;
        try {
            clone = getClass().getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(kind() + " 에 인자 없는 생성자가 없다", e);
        }
        for (Map.Entry<String, Object> entry : args.entrySet()) {
            clone.set(entry.getKey(), copyValue(entry.getValue()));
        }
        // 사본은 <b>같은 원문</b>의 같은 자리를 가리킨다. 사본을 고쳐도 span 은 원문 좌표라
        // 유효하고, 그래야 "복사해서 분석하고 원문을 편집한다" 가 성립한다.
        clone.span(start, end);
        clone.unaryPlus = unaryPlus;
        return clone;
    }

    private static Object copyValue(Object value) {
        if (value instanceof Expression node) {
            return node.copy();
        }
        if (value instanceof List<?> items) {
            List<Object> copied = new ArrayList<>(items.size());
            for (Object item : items) {
                copied.add(copyValue(item));
            }
            return copied;
        }
        return value;
    }

    /**
     * <b>읽은 것과 같은 dialect 로만 부른다.</b> cross-dialect 생성은 하지 않는다 —
     * 두 dialect 를 받는 시그니처를 두지 않는 것으로 강제한다.
     */
    public String sql(Dialect dialect) {
        return dialect.generator().generate(this);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (other == null || getClass() != other.getClass()) {
            return false;
        }
        return args.equals(((Expression) other).args);
    }

    @Override
    public int hashCode() {
        return Objects.hash(getClass(), args);
    }

    /** 디버깅용. 구조 대조에 쓰는 정규 덤프는 {@link AstDump} 다. */
    @Override
    public String toString() {
        return AstDump.of(this);
    }
}
