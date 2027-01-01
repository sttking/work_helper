package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.service.sql.ResultPresentation;
import com.daquv.quvi.util.Hashes;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 한 번의 확인 결과로 알릴지를 정하고, 그 구독의 상태(맞았는가·본 키)를 옮긴다. DB 도 시각도 모른다.
 *
 * <p>같은 상태가 이어지면 다시 알리지 않는다 — "새로 맞을 때" 는 안 맞음→맞음 의 넘어감에서만, "새 행마다" 는 키 칸 값을 처음 보는
 * 행이 있을 때만. 구독한 뒤 첫 확인은 아무것도 보지 않은 상태에서의 변화로 센다.
 */
public final class McpEventJudge {

    private McpEventJudge() {}

    /** 본 키를 이만큼까지 기억한다 — 넘으면 가장 오래 못 본 것부터 잊는다(잊은 키의 행이 다시 오면 새 행으로 알린다). */
    public static final int MAX_SEEN_KEYS = 2000;

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    /**
     * 확인 한 번이 읽은 것. {@code truncated} 면 읽은 행 뒤에 더 있다 — 행 상한에서 멈췄거나 소스가 앞 행만 돌려주었다.
     *
     * @param accessNotices Access Rule 고지 문장 — 비었으면 셰이핑이 걸리지 않았다
     * @param accessRules   이 SQL 에 들어간 Access Rule 의 이름표 — 셰이핑이 없었으면 null
     */
    public record Outcome(List<String> columns, List<Object[]> rows, boolean truncated,
                          List<String> accessNotices, List<Map<String, Object>> accessRules) {

        public Outcome(List<String> columns, List<Object[]> rows, boolean truncated) {
            this(columns, rows, truncated, List.of(), null);
        }
    }

    /** {@code before} 로 쌓은 기억(본 키)을 {@code after} 의 결과와 비교할 수 있는가 — 키 칸과 알림 방식이 같을 때만 그렇다. */
    static boolean sharesMemory(McpEventCondition before, McpEventCondition after) {
        return Objects.equals(before.getKeyColumn(), after.getKeyColumn()) && before.getNotifyOn() == after.getNotifyOn();
    }

    /**
     * @return 알릴 payload, 알릴 것이 없으면 empty
     * @throws IllegalArgumentException 키 칸이 결과에 없을 때 — 상태를 옮기지 않는다
     */
    public static Optional<ObjectNode> judge(McpEventCondition condition, McpEventSubscription s, Outcome outcome) {
        if (condition.getNotifyOn() == McpEventCondition.Notify.NEW_ROWS) {
            int key = indexOf(outcome.columns(), condition.getKeyColumn());
            if (key < 0) {
                throw new IllegalArgumentException("key column `" + condition.getKeyColumn() + "` is not in the result");
            }
            Set<String> seen = new LinkedHashSet<>(s.getSeenKeys() == null ? List.of() : s.getSeenKeys());
            // 옛 키 칸으로 기억한 값은 새 결과와 비교할 수 없다 — 버리고 아무것도 보지 않은 것에서 시작한다.
            if (s.isRebaseline()) seen.clear();
            List<Object[]> fresh = new ArrayList<>();
            Set<String> current = new LinkedHashSet<>();
            for (Object[] row : outcome.rows()) {
                String k = keyText(row[key]);
                if (current.add(k) && !seen.contains(k)) {
                    fresh.add(row);
                }
            }
            // 마지막으로 성공한 확인에 행이 있었을 때만 지금 행을 본 것으로 삼는다 — 본 것이 없는 구독까지 그러면 그 행은 끝내 알려지지 않는다.
            if (s.isRebaseline() && Boolean.TRUE.equals(s.getLastMet())) fresh.clear();
            // 결과에 아직 있는 키는 맨 뒤로 옮긴다 — 처음 본 순서로 자르면 계속 있는 행이 잊혀 새 행으로 다시 알려진다
            seen.removeAll(current);
            seen.addAll(current);
            List<String> kept = new ArrayList<>(seen);
            if (kept.size() > MAX_SEEN_KEYS) {
                kept = new ArrayList<>(kept.subList(kept.size() - MAX_SEEN_KEYS, kept.size()));
            }
            // 알림을 먼저 만든다 — 만들다 실패하면 상태를 옮기지 않아야 그 행이 알리지 않은 채 본 것이 되지 않는다.
            Optional<ObjectNode> data = fresh.isEmpty() ? Optional.empty()
                    : Optional.of(payload(condition, outcome, fresh));
            s.setRebaseline(false);
            s.setSeenKeys(kept);
            s.setLastMet(!outcome.rows().isEmpty());
            return data;
        }
        boolean met = !outcome.rows().isEmpty();
        // lastMet 은 두 알림 방식이 함께 쌓아 고침 뒤에도 그대로 비교된다 — rebaseline 을 보면 안 맞음→맞음 을 삼킨다.
        boolean was = Boolean.TRUE.equals(s.getLastMet());
        Optional<ObjectNode> data = met && !was
                ? Optional.of(payload(condition, outcome, outcome.rows()))
                : Optional.empty();
        s.setRebaseline(false);
        s.setLastMet(met);
        return data;
    }

    static ObjectNode payload(McpEventCondition condition, Outcome outcome, List<Object[]> rows) {
        ObjectNode data = MAPPER.createObjectNode();
        data.put("rowCount", rows.size());
        if (outcome.truncated()) data.put("countTruncated", true);
        // Data Endpoint 와 같은 두 칸이다 — 없으면 Access Rule 로 좁혀진 행 수가 데이터 전체의 행 수로 읽힌다.
        if (outcome.accessRules() != null && !outcome.accessRules().isEmpty()) {
            data.set("accessRules", MAPPER.valueToTree(outcome.accessRules()));
        }
        if (outcome.accessNotices() != null && !outcome.accessNotices().isEmpty()) {
            data.putObject("notices").set("access", MAPPER.valueToTree(outcome.accessNotices()));
        }
        if (condition.getPayload() == McpEventCondition.Payload.ROWS) {
            ArrayNode cols = data.putArray("columns");
            outcome.columns().forEach(cols::add);
            ArrayNode out = data.putArray("rows");
            for (int i = 0; i < rows.size() && i < McpEventCatalog.MAX_PAYLOAD_ROWS; i++) {
                out.add(MAPPER.valueToTree(displayed(rows.get(i))));
            }
            data.put("rowsTruncated", rows.size() > McpEventCatalog.MAX_PAYLOAD_ROWS);
        }
        return data;
    }

    // 설정 없는 mapper 는 Timestamp 를 에폭 밀리초로 쓰고 java.time 값에서 던진다 — 결과를 agent 에게 보이는 자리와 같은 글자로 싣는다.
    private static Object[] displayed(Object[] row) {
        Object[] out = new Object[row.length];
        for (int i = 0; i < row.length; i++) {
            out[i] = ResultPresentation.displayCell(row[i]);
        }
        return out;
    }

    // byte[] 의 toString 은 읽을 때마다 다르다. 본 키는 text store 에 남으므로 binary 를 옮겨 적지 않고 해시로 기억한다.
    private static String keyText(Object cell) {
        return cell instanceof byte[] bytes ? Hashes.sha256Hex(Base64.getEncoder().encodeToString(bytes))
                : String.valueOf(cell);
    }

    private static int indexOf(List<String> columns, String name) {
        if (name == null) return -1;
        for (int i = 0; i < columns.size(); i++) {
            if (name.equalsIgnoreCase(columns.get(i))) return i;
        }
        return -1;
    }
}
