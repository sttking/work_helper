package com.daquv.quviagent.ops;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.PatternSyntaxException;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.ops.log.LogCommandInterpreter;
import com.daquv.quviagent.ops.log.LogRing;
import com.daquv.quviagent.ops.log.LogSecretMasker;
import com.daquv.quviagent.ops.log.LogSources;

import jakarta.annotation.PostConstruct;

/**
 * quring 의 로그 ring 을 읽고, quring-web 이 밀어 준 줄을 받는다. 비밀값은 명령이 보기 전에 가린다 — 가린 뒤의 줄만 grep·sed 가
 * 만진다.
 */
@Component
public class QuringLogs {

    private final LogRing ring;
    private final AgentInstance instance;
    private final int capacity;
    private final long maxChars;
    private final byte[] webKey;

    @Autowired
    QuringLogs(AgentInstance instance, @Value("${quvi.agent.ops.log-ring-capacity:5000}") int capacity,
               @Value("${quvi.agent.ops.log-ring-max-chars:2000000}") long maxChars,
               @Value("${quvi.agent.ops.web-log-key:}") String webKey) {
        this(LogRing.shared(), instance, capacity, maxChars, webKey);
    }

    QuringLogs(LogRing ring, AgentInstance instance, int capacity, long maxChars, String webKey) {
        this.ring = ring;
        this.instance = instance;
        this.capacity = capacity;
        this.maxChars = maxChars;
        this.webKey = (webKey == null ? "" : webKey.strip()).getBytes(StandardCharsets.UTF_8);
    }

    /** quring-web 이 줄을 밀어 넣는 문이 열려 있는가 — 두 서버가 나눠 가질 key 를 정한 배포에서만이다. */
    public boolean webIntakeOn() {
        return webKey.length > 0;
    }

    boolean acceptsWebKey(String given) {
        return webKey.length > 0 && given != null
                && MessageDigest.isEqual(given.strip().getBytes(StandardCharsets.UTF_8), webKey);
    }

    @PostConstruct
    void applyLimits() {
        ring.setCapacity(capacity);
        ring.setMaxChars(maxChars);
    }

    /**
     * @param omittedLines 잘려 빠진 출력 줄 수 — 늘 가장 오래된 쪽(앞)이다
     * @param heldEvents   command 와 무관하게 지금 이 소스 ring 에 든 항목 수. 0 이면 읽을 로그 자체가 없다
     * @param error        읽지 못한 이유. 있으면 나머지는 비어 있다
     */
    public record Read(String sourceName, String output, int lineCount, boolean truncated, int omittedLines,
                       int heldEvents, String instance, String error) {

        static Read error(String sourceName, String message) {
            return new Read(sourceName, null, 0, false, 0, 0, null, message);
        }
    }

    /** @param maxChars 돌려줄 output 의 상한(글자) — 읽는 모델 창의 몫 */
    public Read read(String sourceName, String command, int maxChars) {
        String source = LogSources.ALL.stream().filter(s -> s.equalsIgnoreCase(sourceName) || ("quring_" + s).equalsIgnoreCase(sourceName)).findFirst().orElse(null);
        if (source == null) {
            return Read.error(sourceName, "sourceName `" + sourceName + "` is not one of " + LogSources.ALL);
        }
        List<String> raw = LogSecretMasker.mask(ring.snapshot(source));
        List<String> result;
        try {
            result = LogCommandInterpreter.run(raw, command);
        } catch (PatternSyntaxException e) {
            return Read.error(source, "Invalid regular expression: " + e.getDescription());
        } catch (IllegalArgumentException e) {
            return Read.error(source, e.getMessage());
        } catch (StackOverflowError e) {
            // 그룹 반복 정규식은 줄 길이에 비례해 재귀한다 — Error 라 위 catch 를 지나 턴 스레드를 끝낸다.
            return Read.error(source, "Pattern is too deep for these lines — use a simpler pattern");
        }
        Tail tail = newestWithin(result, maxChars);
        // grep 0건만으로는 "그런 줄이 없었다"와 "이 소스의 로그가 오지 않는다"를 가를 수 없다 — quring-web 은 문의 push 가 꺼진
        // 배포에서 ring 이 영영 비어 있다.
        return new Read(source, tail.text(), result.size(), tail.omittedLines() > 0 || tail.lineCut(),
                tail.omittedLines(), raw.size(), instance.instanceId(), null);
    }

    /** 읽는 쪽의 지금 상태 — 소스마다 든 항목 수. */
    public List<Held> held() {
        return LogSources.ALL.stream().map(s -> new Held(s, ring.size(s))).toList();
    }

    public record Held(String sourceName, int heldEvents) {
    }

    /**
     * 한 턴이 남긴 줄 — workflowId 를 담은 항목을 두 소스에서 오래된 것부터, 최근 {@code max} 건. 비밀값은 가리고 항목마다 {@code cut}
     * 글자에서 자른다(앞에 원인이 있다).
     */
    public List<String> eventsOf(String workflowId, int max, int cut) {
        List<String> found = new ArrayList<>();
        for (String source : LogSources.ALL) {
            for (String line : ring.snapshot(source)) {
                if (line.contains(workflowId)) {
                    String masked = LogSecretMasker.mask(line);
                    found.add(masked.length() > cut ? masked.substring(0, cut) + "...[truncated]" : masked);
                }
            }
        }
        return found.size() > max ? found.subList(found.size() - max, found.size()) : found;
    }

    /** quring-web 이 밀어 준 줄을 그 소스 ring 에 넣는다. 다른 소스는 받지 않는다 — 이 서버 자신의 ring 을 오염시키지 않게. */
    public int ingestWeb(List<String> lines) {
        if (lines == null) {
            return 0;
        }
        // ring 은 capacity 줄만 남기므로 그보다 앞선 줄은 적재하자마자 밀려난다 — 한 호출이 싣는 양을 거기서 끊는다.
        int cap = ring.capacity();
        List<String> kept = cap > 0 && lines.size() > cap ? lines.subList(lines.size() - cap, lines.size()) : lines;
        for (String line : kept) {
            ring.append(LogSources.WEB, line);
        }
        return kept.size();
    }

    record Tail(String text, int omittedLines, boolean lineCut) {
    }

    // 줄은 오래된 것부터라 앞을 남기면 찾던 최근 줄이 빠진다 — 뒤(최근)를 줄 단위로 남기고, 빠진 앞 줄 수를 알려 이어 읽게 한다.
    // 가장 최근 한 줄만으로도 넘치면 그 줄의 앞을 남긴다 — 이벤트의 머리 줄과 원인 예외가 앞에 있다.
    static Tail newestWithin(List<String> lines, int maxChars) {
        int from = lines.size();
        int chars = 0;
        while (from > 0) {
            int add = lines.get(from - 1).length() + (from == lines.size() ? 0 : 1);
            if (chars + add > maxChars) {
                break;
            }
            chars += add;
            from--;
        }
        if (from == lines.size() && !lines.isEmpty()) {
            String last = lines.get(lines.size() - 1);
            return new Tail(last.substring(0, Math.min(last.length(), maxChars)), lines.size() - 1, true);
        }
        return new Tail(String.join("\n", lines.subList(from, lines.size())), from, false);
    }
}
