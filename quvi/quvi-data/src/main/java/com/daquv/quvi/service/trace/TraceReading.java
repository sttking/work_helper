package com.daquv.quvi.service.trace;

import com.daquv.quvi.dto.nl2sql.SqlAttempt;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 한 turn 의 실행 기록이 무슨 뜻인지 quvi-data 가 내리는 판독 — 운영자 콘솔(Trace 상세)과 operator tool 이 같은 답을
 * 받는다. 여섯 가지다: 버려진 LLM 호출, SQL 시도의 주인 Node, 사용자가 받은 표가 붙은 시도, 받은 표 중 답의 표, 오류
 * turn 의 실패 지점, 하위 발화가 붙을 Node.
 *
 * <p>입력이 모두 기록에서 온 값이라 순수 함수다. 번호는 {@code sqlAttempts} 기록의 1부터 센 위치다 — 결과 항목의
 * 번호({@code Item.index})와는 다른 체계다.
 */
public record TraceReading(Set<String> discardedCallIds, List<AttemptReading> attempts, FailurePoint failedAt,
                           Map<String, String> subRunOwners, Integer answerItem) {

    /**
     * @param nodeId 시도를 품은 Node. 끝난 시각이 기록되기 전의 시도면 null
     * @param receivedItem 사용자가 받은 표의 결과 항목 번호. 어느 항목의 표도 아니면 null
     */
    public record AttemptReading(int index, String nodeId, Integer receivedItem) {
    }

    /** @param attemptIndex 실패한 시도의 번호. Node 만 실패로 끝났고 실패한 시도가 없으면 null */
    public record FailurePoint(String nodeId, Integer attemptIndex) {
    }

    public record Step(String nodeId, String nodeName, String status, LocalDateTime start, LocalDateTime end,
                       List<Call> calls) {
    }

    public record Call(String id, LocalDateTime start) {
    }

    public record SubRun(String workflowId, LocalDateTime start) {
    }

    /**
     * @param ok 성공한 항목이다
     * @param rowCount 행이 남은 항목에만. 실패·행이 없는 설정이면 null
     */
    public record Item(int index, boolean ok, String sql, Integer rowCount) {

        public Item(int index, boolean ok, String sql) {
            this(index, ok, sql, null);
        }
    }

    /**
     * @param steps 기록된 Node 순서 그대로
     * @param errored turn 이 {@code error} 로 끝났다
     * @param origin turn 의 시작 시각 — 이보다 앞선 시도 끝 시각(시계 오차)은 여기로 당겨 읽는다
     */
    public static TraceReading of(List<Step> steps, boolean errored, LocalDateTime origin,
                                  List<SqlAttempt> attempts, List<Item> items) {
        return of(steps, errored, origin, attempts, items, List.of());
    }

    /** @param subRuns 이 turn 이 띄운 하위 발화 — 각각이 붙을 Node 를 {@code subRunOwners} 에 싣는다 */
    public static TraceReading of(List<Step> steps, boolean errored, LocalDateTime origin,
                                  List<SqlAttempt> attempts, List<Item> items, List<SubRun> subRuns) {
        return of(steps, errored, origin, attempts, items, subRuns, null);
    }

    /**
     * @param recordedItems 시도 기록에 함께 적힌 결과 항목 번호({@code attempts} 와 같은 길이, 원소는 null 가능). null 이면
     *                      번호가 적히기 전의 기록이라 {@code items} 와 SQL 원문으로 맞춘다
     */
    public static TraceReading of(List<Step> steps, boolean errored, LocalDateTime origin,
                                  List<SqlAttempt> attempts, List<Item> items, List<SubRun> subRuns,
                                  List<Integer> recordedItems) {
        Set<String> discarded = new HashSet<>();
        for (Step step : steps) {
            // 한 Node 는 LLM 을 한 번 부른다. 같은 Node 에 호출이 더 붙는 것은 일시적 응답 오류를 그 Node 안에서
            // 다시 부른 때뿐이라 마지막 것 앞의 호출은 버린 시도다.
            List<Call> sorted = step.calls().stream()
                    .sorted(Comparator.comparing(Call::start, Comparator.nullsLast(Comparator.naturalOrder())))
                    .toList();
            for (int i = 0; i < sorted.size() - 1; i++) {
                discarded.add(sorted.get(i).id());
            }
        }

        List<String> owners = new ArrayList<>();
        for (SqlAttempt attempt : attempts) {
            Step owner = attempt.endedAt() == null ? null : ownerOf(steps, atLeast(attempt.endedAt(), origin));
            owners.add(owner == null ? null : owner.nodeId());
        }
        List<Integer> received = recordedItems != null && recordedItems.size() == attempts.size() ? recordedItems
                : receivedItems(attempts, items);

        List<AttemptReading> readings = new ArrayList<>();
        for (int i = 0; i < attempts.size(); i++) {
            readings.add(new AttemptReading(i + 1, owners.get(i), received.get(i)));
        }
        FailurePoint failedAt = errored ? failurePoint(steps, attempts, owners) : null;
        return new TraceReading(Set.copyOf(discarded), List.copyOf(readings), failedAt,
                subRunOwners(steps, subRuns), answerItem(items));
    }

    // 채팅의 데이터 판이 답의 표로 세우는 항목과 같은 규칙 — 문장이 있는 성공 항목 중 행이 나온 마지막, 없으면 마지막.
    // 문장 없는 항목은 답의 표가 되지 않는다. 고를 항목이 없으면 null.
    private static Integer answerItem(List<Item> items) {
        Item answer = null;
        Item lastOk = null;
        for (Item item : items) {
            if (!item.ok() || item.sql() == null || item.sql().isBlank()) {
                continue;
            }
            lastOk = item;
            if (item.rowCount() != null && item.rowCount() > 0) {
                answer = item;
            }
        }
        Item picked = answer != null ? answer : lastOk;
        return picked == null ? null : picked.index();
    }

    // 하위가 붙는 Node 는 하위가 시작한 때 돌던 Node 다. 시도의 주인과 달리 그 전에 시작한 Node 로 물러서지도, turn
    // 시작 시각으로 당겨 읽지도 않는다 — 돌던 Node 가 없으면 싣지 않고, 그 하위는 어느 Node 에도 붙지 않는다.
    private static Map<String, String> subRunOwners(List<Step> steps, List<SubRun> subRuns) {
        Map<String, String> owners = new HashMap<>();
        for (SubRun subRun : subRuns) {
            Step owner = subRun.start() == null ? null : runningAt(steps, subRun.start());
            if (owner != null) {
                owners.put(subRun.workflowId(), owner.nodeId());
            }
        }
        return Map.copyOf(owners);
    }

    // ExecuteSql 은 Node 안에서 돈다 — 끝난 시각을 품은 Node 가 그 시도의 주인이다. 시계 오차로 어느 Node 에도 안
    // 들면 그 전에 시작한 마지막 Node 다.
    private static Step ownerOf(List<Step> steps, LocalDateTime at) {
        Step inside = runningAt(steps, at);
        if (inside != null) {
            return inside;
        }
        Step before = null;
        for (Step step : steps) {
            if (step.start() != null && !step.start().isAfter(at)) {
                before = step;
            }
        }
        return before;
    }

    // 병렬 구간이면 늦게 시작한 쪽(더 안쪽)을 고른다.
    private static Step runningAt(List<Step> steps, LocalDateTime at) {
        Step inside = null;
        for (Step step : steps) {
            if (step.start() == null || step.start().isAfter(at)) {
                continue;
            }
            // 아직 안 끝난 Node 는 turn 끝까지 걸친다
            boolean contains = step.end() == null || !at.isAfter(step.end());
            if (contains && (inside == null || !step.start().isBefore(inside.start()))) {
                inside = step;
            }
        }
        return inside;
    }

    private static LocalDateTime atLeast(LocalDateTime at, LocalDateTime origin) {
        return origin != null && at.isBefore(origin) ? origin : at;
    }

    /**
     * 시도마다 사용자가 받은 표의 결과 항목 번호({@code attempts} 와 같은 길이, 어느 항목의 표도 아니면 null).
     * <b>원본 시도 SQL</b> 이어야 한다 — Masking 치환본은 결과 항목의 SQL 과 맞지 않는다.
     */
    // 결과 항목(사용자에게 나간 문장)과 시도(재시도 포함)는 번호가 다른 체계다 — 같은 SQL 원문으로 맞춘다.
    // 같은 문장을 여러 번 돌렸으면(timeout 재시도) 성공한 마지막 시도가 표의 주인이다.
    public static List<Integer> receivedItems(List<SqlAttempt> attempts, List<Item> items) {
        Integer[] received = new Integer[attempts.size()];
        for (Item item : items) {
            String key = sqlKey(item.sql());
            if (key == null) {
                continue;
            }
            int match = -1;
            for (int i = 0; i < attempts.size(); i++) {
                if (received[i] != null || !key.equals(sqlKey(attempts.get(i).sql()))) {
                    continue;
                }
                if (match < 0 || (failed(attempts.get(match)) && !failed(attempts.get(i)))
                        || failed(attempts.get(match)) == failed(attempts.get(i))) {
                    match = i;
                }
            }
            if (match >= 0) {
                received[match] = item.index();
            }
        }
        return Arrays.asList(received);
    }

    // 공백·대소문자 차이는 같은 문장이다 — 저장된 결과의 SQL 과 시도 기록의 SQL 은 다른 자리에서 적혔다.
    static String sqlKey(String sql) {
        if (sql == null || sql.isBlank()) {
            return null;
        }
        return sql.trim().replaceAll("\\s+", " ").replaceAll(";$", "").toLowerCase(Locale.ROOT);
    }

    private static boolean failed(SqlAttempt attempt) {
        return attempt.errorMessage() != null && !attempt.errorMessage().isBlank();
    }

    // 실패로 끝난 Node 가 있으면 그 Node 의, 없으면 실패한 시도를 가진 마지막 Node 의 마지막 실패 시도를 짚는다.
    private static FailurePoint failurePoint(List<Step> steps, List<SqlAttempt> attempts, List<String> owners) {
        Step failedStep = null;
        for (Step step : steps) {
            if ("error".equals(step.status())) {
                failedStep = step;
            }
        }
        if (failedStep != null) {
            return new FailurePoint(failedStep.nodeId(), lastFailedAttempt(failedStep.nodeId(), attempts, owners));
        }
        FailurePoint point = null;
        for (Step step : steps) {
            Integer last = lastFailedAttempt(step.nodeId(), attempts, owners);
            if (last != null) {
                point = new FailurePoint(step.nodeId(), last);
            }
        }
        return point;
    }

    // 한 Node 안의 시도는 시작 순이다(끝난 시각 − 실행 시간). 같으면 기록 순.
    private static Integer lastFailedAttempt(String nodeId, List<SqlAttempt> attempts, List<String> owners) {
        Integer last = null;
        LocalDateTime lastStart = null;
        for (int i = 0; i < attempts.size(); i++) {
            SqlAttempt attempt = attempts.get(i);
            if (!nodeId.equals(owners.get(i)) || !failed(attempt)) {
                continue;
            }
            LocalDateTime start = attempt.endedAt().minusNanos((attempt.execTimeMs() == null ? 0 : attempt.execTimeMs())
                    * 1_000_000L);
            if (lastStart == null || !start.isBefore(lastStart)) {
                last = i + 1;
                lastStart = start;
            }
        }
        return last;
    }
}
