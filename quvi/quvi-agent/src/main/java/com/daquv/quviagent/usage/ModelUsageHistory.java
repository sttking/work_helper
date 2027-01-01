package com.daquv.quviagent.usage;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.adapter.event.OrchestratorEvent.ModelTokens;
import com.daquv.quviagent.adapter.event.OrchestratorEvent.ModelTokens.Count;
import com.daquv.quviagent.adapter.event.OrchestratorEvent.ModelTokens.Model;

import lombok.extern.slf4j.Slf4j;

/**
 * 모델마다 한 시간에 쓴 토큰의 합 — 대화의 턴이 쓴 것만 센다(제목 짓기·이어 물을 질문처럼 턴 밖에서 부른 것은 없다).
 *
 * <p>invariant: 같은 토큰을 두 번 세지 않는다. 합계를 말하는 오케스트레이터는 앞서 말한 합계에서 늘어난 만큼만 세고, 앞의 합계를 모르는
 * 이어 연 대화의 첫 합계는 세지 않고 다음의 기준으로만 둔다 — 모자라게 셀 수는 있어도 지난 것을 지금 쓴 것으로 세지 않는다.
 */
@Slf4j
@Service
public class ModelUsageHistory {

    /** 이름을 모르는 모델. */
    static final String UNKNOWN = "unknown";
    private static final int MODEL_MAX = 200;

    private final QuringModelUsageRepository hours;
    private final QuringSessionModelUsageRepository totals;
    private final TransactionTemplate tx;

    @Autowired
    ModelUsageHistory(QuringModelUsageRepository hours, QuringSessionModelUsageRepository totals,
                      PlatformTransactionManager transactionManager) {
        this.hours = hours;
        this.totals = totals;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** 적지 못해도 던지지 않는다 — 턴은 이 집계와 상관없이 돈다. */
    public void record(String sessionId, ModelTokens tokens, Instant at) {
        List<Model> named = tokens.models().stream().map(ModelUsageHistory::named).toList();
        // 0 뿐인 합계는 실패한 턴이 싣는 빈 값이다 — 기준으로 두면 다음 턴에 지난 것을 모두 다시 센다.
        if (named.stream().allMatch(m -> m.inputTokens() + m.outputTokens() <= 0)) {
            return;
        }
        LocalDateTime hour = utc(at.truncatedTo(ChronoUnit.HOURS));
        try {
            for (int attempt = 1; ; attempt++) {
                try {
                    count(sessionId, tokens.orchestrator(), tokens.count(), named, hour);
                    return;
                } catch (DataIntegrityViolationException | PessimisticLockingFailureException e) {
                    // 다른 인스턴스가 이 시간의 줄을 먼저 넣었거나 서로 막혀 되돌려졌다 — 묶음이 통째로 없던 일이니 처음부터 다시 센다.
                    if (attempt == AccountUsageHistory.ATTEMPTS) {
                        throw e;
                    }
                }
            }
        } catch (DataAccessException | TransactionException e) {
            // 연결을 얻지 못한 것은 DataAccessException 이 아니라 TransactionException 으로 온다.
            log.warn("[model-usage] the tokens of {} could not be counted: {}", tokens.orchestrator(), e.toString());
        }
    }

    /** 토큰의 합 — {@code input} 은 캐시에서 읽은 {@code cachedInput} 을 품는다. */
    public record Tokens(long input, long cachedInput, long output) {

        public Tokens plus(Tokens o) {
            return new Tokens(input + o.input, cachedInput + o.cachedInput, output + o.output);
        }
    }

    /** 한 오케스트레이터의 모델 하나 — 쓰지 않은 칸은 {@code points} 에 없다. */
    public record Series(String orchestrator, String model, SortedMap<Instant, Tokens> points) {
    }

    /** {@code from} 이 든 한 시간부터 {@code to} 앞까지를 {@code bucketOf} 의 칸으로 더한다. */
    public List<Series> read(Instant from, Instant to, UnaryOperator<Instant> bucketOf) {
        Map<List<String>, Series> out = new LinkedHashMap<>();
        for (Object[] row : hours.between(utc(from.truncatedTo(ChronoUnit.HOURS)), utc(to))) {
            List<String> key = List.of((String) row[0], (String) row[1]);
            out.computeIfAbsent(key, k -> new Series(k.get(0), k.get(1), new TreeMap<>())).points()
                    .merge(bucketOf.apply(((LocalDateTime) row[2]).toInstant(ZoneOffset.UTC)),
                            new Tokens((Long) row[3], (Long) row[4], (Long) row[5]), Tokens::plus);
        }
        return List.copyOf(out.values());
    }

    /** 남아 있는 가장 이른 시간 — 이력이 없으면 비어 있다. */
    public Optional<Instant> since() {
        return Optional.ofNullable(hours.firstBucket()).map(at -> at.toInstant(ZoneOffset.UTC));
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    private void count(String sessionId, String orchestrator, Count count, List<Model> models, LocalDateTime hour) {
        tx.executeWithoutResult(status -> {
            List<Model> spent = count == Count.CALL ? models : grown(sessionId, orchestrator, count, models);
            for (Model m : spent) {
                if (m.inputTokens() + m.outputTokens() > 0 && hours.add(orchestrator, m.name(), hour, m.inputTokens(),
                        m.cachedInputTokens(), m.outputTokens()) == 0) {
                    hours.saveAndFlush(new QuringModelUsage(orchestrator, m.name(), hour, m.inputTokens(),
                            m.cachedInputTokens(), m.outputTokens()));
                }
            }
        });
    }

    private List<Model> grown(String sessionId, String orchestrator, Count count, List<Model> now) {
        Map<String, QuringSessionModelUsage> before = totals.findBySessionIdAndOrchestrator(sessionId, orchestrator).stream()
                .collect(Collectors.toMap(QuringSessionModelUsage::getModelName, Function.identity()));
        totals.deleteOf(sessionId, orchestrator);
        for (Model m : now) {
            totals.saveAndFlush(new QuringSessionModelUsage(sessionId, orchestrator, m.name(), m.inputTokens(),
                    m.cachedInputTokens(), m.outputTokens()));
        }
        if (count == Count.RUNNING && before.isEmpty()) {
            return List.of();
        }
        // 하나라도 줄었으면 오케스트레이터가 합계를 0 부터 다시 센 것이다(/clear).
        boolean restarted = count == Count.RUNNING_FROM_ZERO || now.stream().anyMatch(m -> {
            QuringSessionModelUsage b = before.get(m.name());
            return b != null && (m.inputTokens() < b.getInputTokens() || m.outputTokens() < b.getOutputTokens());
        });
        if (restarted) {
            return now;
        }
        List<Model> out = new ArrayList<>();
        for (Model m : now) {
            QuringSessionModelUsage b = before.get(m.name());
            out.add(b == null ? m : new Model(m.name(), m.inputTokens() - b.getInputTokens(),
                    Math.max(0, m.cachedInputTokens() - b.getCachedInputTokens()), m.outputTokens() - b.getOutputTokens()));
        }
        return out;
    }

    private static Model named(Model m) {
        String name = m.name() == null || m.name().isBlank() ? UNKNOWN : m.name().strip();
        return new Model(name.length() > MODEL_MAX ? name.substring(0, MODEL_MAX) : name, m.inputTokens(),
                m.cachedInputTokens(), m.outputTokens());
    }
}
