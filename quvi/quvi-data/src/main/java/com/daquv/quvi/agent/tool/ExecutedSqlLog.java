package com.daquv.quvi.agent.tool;

import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;

/**
 * ExecuteSql 이 실행한 문장 — 자리 번호가 응답의 resultIndex 다. 이어 읽기는 그 문장을 다시 실행한다. 번호는 session 의
 * 것이라 turn 마다 새 목록으로 복원된다 — 비워 두면 앞 turn 의 번호가 이번 turn 의 다른 문장을 가리킨다.
 *
 * <p>스레드 안전하다 — ExecuteSql 이 함께 실행돼도 번호와 영속이 한 lock 아래에서 정해진다.
 */
@Slf4j
public final class ExecutedSqlLog {

    private final List<String> sql = new ArrayList<>();

    /** nullable. 문장이 더해질 때마다 session 에 영속 — 취소된 turn 의 번호도 다음 turn 에서 같은 문장을 가리켜야 한다. */
    private Consumer<List<String>> onChanged;

    /** session 의 문장 목록을 되살리지 못했다 — 이 목록이 매길 번호가 앞 turn 이 내준 번호와 겹칠 수 있다. */
    private boolean unknown;

    /** 첫 문장의 번호. */
    private int base;

    /** session 복원용 — listener 를 부르지 않는다. null 은 되살리지 못한 session 이다 — 이 목록은 번호를 내주지 않는다. */
    public void seed(Collection<String> restored) {
        synchronized (sql) {
            if (restored == null) {
                unknown = true;
                return;
            }
            sql.addAll(restored);
        }
    }

    /**
     * 번호를 0 이 아니라 {@code base} 부터 센다 — 다른 instance 가 앞 번호를 내준 session 을 이어받을 때다. 앞 번호로 온 이어 읽기는 다른
     * 문장을 가리키지 않고 없는 번호가 된다. 문장이 더해지기 전에만 부른다.
     */
    public void numberFrom(int base) {
        synchronized (sql) {
            this.base = base;
        }
    }

    public void onChanged(Consumer<List<String>> listener) {
        synchronized (sql) {
            this.onChanged = listener;
        }
    }

    /**
     * @return 그 문장의 resultIndex. session 에 남기지 못했거나 session 의 목록을 되살리지 못했으면 -1 — 그 번호는 다음
     *         turn 에 다른 문장을 가리킬 수 있어 내주지 않는다
     */
    public int record(String statement) {
        int index;
        // 영속도 잠근 채로 — ExecuteSql 이 함께 실행되면 늦게 뜬 snapshot 이 먼저 뜬 것을 덮어 번호가 빠진 채 남을 수 있다.
        synchronized (sql) {
            // 짧은 목록을 영속하면 session 에 남은 더 긴 목록을 덮는다 — 되살리지 못한 turn 은 쓰지도 않는다.
            if (unknown) {
                return -1;
            }
            sql.add(statement);
            index = base + sql.size() - 1;
            if (onChanged != null) {
                try {
                    onChanged.accept(List.copyOf(sql));
                } catch (RuntimeException e) {
                    log.warn("실행한 SQL 영속 실패 — 이 번호를 내주지 않는다: {}", e.toString());
                    index = -1;
                }
            }
        }
        return index;
    }

    /** {@code resultIndex} 의 문장 — 없으면 {@code null}. */
    public String at(Integer resultIndex) {
        synchronized (sql) {
            int at = resultIndex == null ? -1 : resultIndex - base;
            return at < 0 || at >= sql.size() ? null : sql.get(at);
        }
    }

    /** 사본이다. */
    public List<String> all() {
        synchronized (sql) {
            return List.copyOf(sql);
        }
    }
}
