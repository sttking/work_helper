package com.daquv.quvi.service.queryguard.gate.similarity.wlknn;

import com.daquv.quvi.sqlast.Expression;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * 이 백엔드의 트리 순회 — <b>너비 우선</b>이다.
 *
 * <p>{@code Expression.walk()} 의 깊이 우선을 쓰지 않는다. 상관 서브질의 판정이 "앞서 처리한
 * SELECT 에서 모은 바깥 참조" 를 읽으며 진행하므로, SELECT 를 만나는 순서가 결과를 가른다 —
 * 중첩된 상관 서브질의에서만 갈리지만 갈리면 조용히 갈린다. 이 순서는 이 표현을 정의한 구현의
 * 것이고, 바꾸는 것은 표현을 바꾸는 것이다.
 */
final class AstWalk {

    private AstWalk() {
    }

    /** 너비 우선 전체 순회(자신 포함). */
    static List<Expression> all(Expression root) {
        List<Expression> found = new ArrayList<>();
        Deque<Expression> queue = new ArrayDeque<>();
        queue.add(root);
        while (!queue.isEmpty()) {
            Expression node = queue.removeFirst();
            found.add(node);
            queue.addAll(node.children());
        }
        return found;
    }

    @SafeVarargs
    static List<Expression> findAll(Expression root, Class<? extends Expression>... types) {
        List<Expression> found = new ArrayList<>();
        for (Expression node : all(root)) {
            if (isAny(node, types)) {
                found.add(node);
            }
        }
        return found;
    }

    /** 너비 우선이라 <b>가장 얕은</b> 것이 나온다. 없으면 {@code null}. */
    @SafeVarargs
    static Expression find(Expression root, Class<? extends Expression>... types) {
        for (Expression node : all(root)) {
            if (isAny(node, types)) {
                return node;
            }
        }
        return null;
    }

    @SafeVarargs
    static boolean has(Expression root, Class<? extends Expression>... types) {
        return find(root, types) != null;
    }

    @SafeVarargs
    static boolean isAny(Expression node, Class<? extends Expression>... types) {
        for (Class<? extends Expression> type : types) {
            if (type.isInstance(node)) {
                return true;
            }
        }
        return false;
    }
}
