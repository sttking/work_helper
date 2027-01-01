package com.daquv.quvi.service.starterquestion;

import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.starterquestion.UtteranceDrawStore.Outcome;
import com.daquv.quvi.service.starterquestion.UtteranceDrawStore.Kind;
import com.daquv.quvi.service.starterquestion.UtteranceDrawStore.Report;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 수확 한 번의 단계별 건수와 게이트에 건 문장의 행방을 모은다(SQ-C6). 수확이 끝나는 곳에서 {@link Report} 로 굳는다.
 * 한 수확 안에서만 쓰고 스레드 사이에 나누지 않는다.
 */
public final class HarvestReport {

    // 읽기 — chat turn 이 어디서 빠졌나
    static final String READ = "read";
    static final String NOT_CHAT = "notChat";
    static final String NO_ASK_DATA = "noAskData";
    static final String EXCLUDED_USER = "excludedUser";
    static final String NOT_ENDED = "notEnded";
    static final String RETRACTED = "retracted";
    static final String CORRECTED = "corrected";
    static final String VOC = "voc";
    static final String NO_ROWS = "noRows";
    static final String NO_RATING = "noRating";
    // 남은 turn
    static final String SIMPLE = "simple";
    static final String COMPOUND = "compound";
    static final String TOO_LONG = "tooLong";
    static final String TAKEN = "taken";
    static final String KIND_OFF = "kindOff";
    // 묶기와 게이트
    static final String GROUPS = "groups";
    static final String GROUPS_BELOW = "groupsBelow";
    static final String NOT_STANDALONE = "notStandalone";
    static final String GATED = "gated";
    static final String ITEMS = "items";
    static final String WITHDRAWN = "withdrawn";
    static final String FOLLOW_UPS = "followUps";
    static final String REWRITE_FAILED = "rewriteFailed";
    static final String REWRITE_LIMIT = "rewriteLimit";

    // 게이트에 건 문장의 행방
    static final String CANDIDATE = "CANDIDATE";
    static final String WOULD_VERIFY = "WOULD_VERIFY";
    static final String LOW_SCORE = "LOW_SCORE";
    static final String POOL_DUPLICATE = "POOL_DUPLICATE";
    static final String DATE_DROPPED = "DATE_DROPPED";
    static final String DUPLICATE = "DUPLICATE";
    static final String VERIFY_FAILED = "VERIFY_FAILED";
    static final String BUDGET = "BUDGET";
    static final String QUEUE_FULL = "QUEUE_FULL";
    // 게이트에 걸기 전에 멈춘 행방 — 날짜를 바꾸니 이미 후보인 문장(상태 무관). 장부에는 남지 않는다
    static final String EARLIER_DECISION = "EARLIER_DECISION";
    // 장부에만 남는 행방 — 고쳐 쓰기가 굳은 채 멈춘 이어 묻기. 게이트에 걸지 않아 기록의 문장 목록에는 없고 REWRITE_FAILED 로 센다
    static final String NOT_REWRITTEN = "NOT_REWRITTEN";

    /** 게이트에 건 문장의 행방 — 문장 장부가 받는 것(SQ-I42). */
    public static final Set<String> LEDGER_FATES = Set.of(CANDIDATE, LOW_SCORE, POOL_DUPLICATE, DATE_DROPPED, DUPLICATE,
            VERIFY_FAILED, BUDGET, QUEUE_FULL);

    // 문장이 멀리 간 순서 — 게이트 순서(SQ-I37)다. DUPLICATE 가 맨 앞인 이유: 같은 문장의 다른 묶음이 대신 갔다는 말이라 그 문장이
    // 어디까지 갔는지는 말하지 않는다.
    private static final List<String> FATES_BY_REACH = List.of(DUPLICATE, DATE_DROPPED, LOW_SCORE, POOL_DUPLICATE,
            QUEUE_FULL, BUDGET, VERIFY_FAILED, CANDIDATE);

    /** 같은 문장이 {@code fate} 로 멈춘 것이 {@code other} 로 멈춘 것보다 멀리 갔나. 둘 다 {@link #LEDGER_FATES} 의 하나다. */
    static boolean wentFurther(String fate, String other) {
        return FATES_BY_REACH.indexOf(fate) > FATES_BY_REACH.indexOf(other);
    }

    private final Map<String, Integer> counts = new LinkedHashMap<>();
    private final List<Outcome> outcomes = new ArrayList<>();

    void add(String key) {
        counts.merge(key, 1, Integer::sum);
    }

    void set(String key, int n) {
        counts.put(key, n);
    }

    int count(String key) {
        return counts.getOrDefault(key, 0);
    }

    void outcome(Kind kind, String sentence, String original, int askers, String fate) {
        add("fate." + fate);
        // 고른 문장마다 한 줄 — 잘라 내면 잘린 문장은 "왜 빠졌나" 에 답이 없고, 목록은 다 보인 것처럼 보인다.
        outcomes.add(new Outcome(kind, sentence, original, askers, fate));
    }

    Report running(LocalDateTime at, boolean dryRun, LeaseService.Owner holder) {
        return new Report(at, dryRun, "RUNNING", null, Map.of(), List.of(), holder);
    }

    Report done(LocalDateTime at, boolean dryRun) {
        return new Report(at, dryRun, "DONE", null, Map.copyOf(counts), List.copyOf(outcomes), null);
    }

    Report failed(LocalDateTime at, boolean dryRun, String reason) {
        return new Report(at, dryRun, "FAILED", reason, Map.copyOf(counts), List.copyOf(outcomes), null);
    }
}
