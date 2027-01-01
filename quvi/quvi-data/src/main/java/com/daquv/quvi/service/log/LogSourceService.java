package com.daquv.quvi.service.log;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.config.LogSourceProperties;
import com.daquv.quvi.config.LogSourceProperties.LogSourceEntry;
import com.daquv.quvi.config.LogSourceProperties.Transport;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.regex.PatternSyntaxException;

/**
 * getLog 의 소스 읽기. in-process ring 에서 라인을 가져와, 에이전트가 준 bash 류 command 를
 * {@link LogCommandInterpreter} 로 JVM 에서 해석한다. 외부 셸/프로세스/파일을 일절 띄우지 않는다.
 */
@Service
public class LogSourceService {

    private final LogSourceProperties properties;
    private final InstanceIdProvider instanceIdProvider;
    private final LogRingBuffer ring;

    @Autowired
    public LogSourceService(LogSourceProperties properties, InstanceIdProvider instanceIdProvider) {
        this(properties, instanceIdProvider, LogRingBuffer.shared());
    }

    LogSourceService(LogSourceProperties properties, InstanceIdProvider instanceIdProvider, LogRingBuffer ring) {
        this.properties = properties;
        this.instanceIdProvider = instanceIdProvider;
        this.ring = ring;
    }

    public record LogReadRequest(String sourceName, String command) {}

    /**
     * @param omittedLines 잘려 빠진 출력 줄 수 — 늘 가장 오래된 쪽(앞)이다
     * @param heldEvents   command 와 무관하게 지금 이 소스 ring 에 든 항목 수. 0 이면 읽을 로그 자체가 없다
     */
    public record LogReadResult(
        String sourceName,
        String output,
        int lineCount,
        boolean truncated,
        int omittedLines,
        int heldEvents,
        String instance,
        String error
    ) {
        static LogReadResult error(String sourceName, String message) {
            return new LogReadResult(sourceName, null, 0, false, 0, 0, null, message);
        }
    }

    @PostConstruct
    void applyCapacity() {
        ring.setCapacity(properties.ringCapacity());
        ring.setMaxChars(properties.ringMaxChars());
    }

    /**
     * 외부(web_quvi)가 push 한 로그 라인을 해당 source ring 에 적재.
     * PUSH transport 로 등록된 source 만 허용 (SELF ring 오염 방지).
     *
     * @return 적재된 줄 수, 미등록/비-PUSH source 면 -1
     */
    public int ingest(String sourceName, List<String> lines) {
        LogSourceEntry entry = properties.sources().stream()
                .filter(e -> e.name().equalsIgnoreCase(sourceName)
                        && e.transport() == Transport.PUSH)
                .findFirst()
                .orElse(null);
        if (entry == null) {
            return -1;
        }
        if (lines == null) {
            return 0;
        }
        // ring 은 capacity 줄만 남기므로 그보다 앞선 줄은 적재하자마자 밀려난다 — 한 호출이 싣는 양을 거기서 끊는다.
        int capacity = properties.ringCapacity();
        List<String> kept = capacity > 0 && lines.size() > capacity
                ? lines.subList(lines.size() - capacity, lines.size())
                : lines;
        // read·SlowEventReader 는 registry 의 철자(entry.name())로 ring 을 찾는다 — 호출자의 철자로 쌓으면 읽히지 않는다.
        for (String line : kept) {
            ring.append(entry.name(), line);
        }
        return kept.size();
    }

    /** @param maxChars 돌려줄 output 의 상한(글자) — 읽는 node 모델 창의 몫 */
    public LogReadResult read(LogReadRequest req, int maxChars) {
        LogSourceEntry entry = properties.sources().stream()
                .filter(e -> e.name().equalsIgnoreCase(req.sourceName()))
                .findFirst()
                .orElse(null);
        if (entry == null) {
            return LogReadResult.error(req.sourceName(), "Log source not found: " + req.sourceName());
        }

        // SELF / PUSH — 둘 다 quvi in-process ring 이다.
        // 비밀값은 명령이 보기 전에 가린다 — 가린 뒤의 줄만 grep·sed 가 만진다.
        List<String> raw = LogSecretMasker.mask(ring.snapshot(entry.name()));

        List<String> result;
        try {
            result = LogCommandInterpreter.run(raw, req.command());
        } catch (PatternSyntaxException e) {
            return LogReadResult.error(req.sourceName(), "Invalid regular expression: " + e.getMessage());
        } catch (IllegalArgumentException e) {
            return LogReadResult.error(req.sourceName(), e.getMessage());
        } catch (StackOverflowError e) {
            // 그룹 반복 정규식은 줄 길이에 비례해 재귀한다 — Error 라 위 catch 와 호출자의 catch (Exception) 를 모두 지나 콘솔 agent 스레드를 끝낸다.
            return LogReadResult.error(req.sourceName(), "Pattern is too deep for these lines — use a simpler pattern");
        }

        Tail tail = newestWithin(result, maxChars);
        // grep 0건만으로는 "그런 줄이 없었다"와 "이 소스의 로그가 오지 않는다"를 가를 수 없다 — Slow Log 화면이 소스별
        // 항목 수를 내리는 것과 같은 이유다. web_quvi 는 push 가 꺼진 배포에서 ring 이 영영 비어 있다.
        return new LogReadResult(req.sourceName(), tail.text(), result.size(), tail.omittedLines() > 0 || tail.lineCut(),
                tail.omittedLines(), raw.size(), instanceIdProvider.get(), null);
    }

    record Tail(String text, int omittedLines, boolean lineCut) {}

    // 줄은 오래된 것부터라 앞을 남기면 찾던 최근 줄이 빠진다 — 뒤(최근)를 줄 단위로 남기고, 빠진 앞 줄 수를 알려 이어 읽게 한다.
    // 가장 최근 한 줄만으로도 넘치면 그 줄의 앞을 남긴다 — 이벤트의 머리 줄과 원인 예외가 앞에 있다.
    static Tail newestWithin(List<String> lines, int maxChars) {
        int from = lines.size();
        int chars = 0;
        while (from > 0) {
            int add = lines.get(from - 1).length() + (from == lines.size() ? 0 : 1);
            if (chars + add > maxChars) break;
            chars += add;
            from--;
        }
        if (from == lines.size() && !lines.isEmpty()) {
            String last = lines.get(lines.size() - 1);
            return new Tail(last.substring(0, maxChars), lines.size() - 1, true);
        }
        return new Tail(String.join("\n", lines.subList(from, lines.size())), from, false);
    }
}
