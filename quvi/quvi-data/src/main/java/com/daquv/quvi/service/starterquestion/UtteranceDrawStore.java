package com.daquv.quvi.service.starterquestion;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * 발화 뽑기의 후보·결정·예시·마지막 수확 기록 — text_store entity({@code STARTER_QUESTION_DRAW}, universeId)의 field 들이다.
 * 실험 기능이라 표를 두지 않는다: 걷어낼 때 field 들과 이 class 만 지운다. 칸 수·수확 시간·수확이 읽은 지점·마지막으로 시작한 시각은
 * 짧은 고정 값이라 Universe 설정 행의 컬럼에 둔다.
 *
 * <p>저장된 값이 있는데 읽을 수 없으면 {@link Unreadable} 을 던진다. 읽는 쪽이 모름으로 다룬다(SQ-C5 · SQ-C6) — 채팅 화면은
 * 뽑기 없이 내보낸다(SQ-I3). 시각이 든 값은 {@code DATE_AS_STRING} 으로 쓴다: DEFAULT 는 java.time 을 모른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UtteranceDrawStore {

    /** 단순·복합 칸의 상한 — Gold 칸과 같은 슬롯 크기다. */
    public static final int MAX_SLOTS = 5;
    /** 검토 대기의 안전 한도(SQ-I29). */
    public static final int QUEUE_LIMIT = 20;
    /** 한 수확의 확인 실행 기본 상한 — Universe 가 바꿀 수 있다(SQ-I28). */
    public static final int DEFAULT_MAX_VERIFICATIONS = 10;
    public static final int DEFAULT_INTERVAL_HOURS = 24;
    /** 칸 수 자리에 적힌 "모름" — 옮기지 못한 옛 칸 수다. 읽으면 {@link Unreadable} 이고, 칸 수를 다시 저장하면 풀린다. */
    public static final int UNKNOWN_SLOTS = -1;
    /** 수확 시간대 수의 상한 — 수확 시간이 Universe 설정 행의 한 칸에 들게 한다. 요일마다 둘씩 두어도 남는다. */
    public static final int MAX_WINDOWS = 20;
    // 칸(VARCHAR(1200))은 byte 로 잰다. HH:mm 시간대 MAX_WINDOWS 개가 넉넉히 든다.
    static final int MAX_SCHEDULE_JSON_BYTES = 1200;

    private static final ObjectMapper DATES = JsonMappers.DATE_AS_STRING;
    private static final String CANDIDATES_FIELD = "utteranceCandidates";
    private static final String EXAMPLES_FIELD = "utteranceExamples";
    private static final String REPORT_FIELD = "utteranceReport";
    private static final String EXCLUDED_FIELD = "utteranceExcluded";
    private static final String LEDGER_FIELD = "utteranceLedger";

    /** 검수 체크 — 고정 일곱(SQ-I34). */
    public static final List<String> CHECKS = List.of("alone", "noone", "worth", "answer", "wait", "fit", "timely");

    /** @param operatorUserId 칸을 켜 저장한 사람 — 확인 실행이 그 사람으로 돈다(SQ-I28). 꺼져 있으면 null */
    public record Slots(int simple, int compound, String operatorUserId) {
        public static final Slots NONE = new Slots(0, 0, null);

        public Slots(int simple, int compound) {
            this(simple, compound, null);
        }

        public boolean any() {
            return simple > 0 || compound > 0;
        }
    }

    public enum Kind { SIMPLE, COMPOUND }

    public enum State { AWAITING, APPROVED, REJECTED }

    /**
     * 질문 평가(SQ-I35). 어떤 길·프롬프트·모델이 냈는지를 함께 남긴다 — 나중에 판정을 사람의 평가와 견줄 때 쓴다(SQ-I42).
     * 이유는 쓰지 않는다 — 이 칸이 생기기 전에 저장된 평가에 든 이유는 읽을 때 버린다.
     *
     * @param duplicateOf 풀에서 같은 것을 묻는다고 본 문장, 없으면 null
     * @param promptVersion 평가에 쓴 프롬프트 글의 지문, 모르면 null
     * @param method 평가를 낸 길 — {@code HEAD}·{@code PROVIDER}·{@code GENERATION}, 모르면 null
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Judgement(int score, String duplicateOf, String promptVersion, String model, String method) {
        public Judgement(int score) {
            this(score, null, null, null, null);
        }

        Judgement withDuplicateOf(String pool) {
            return new Judgement(score, pool, promptVersion, model, method);
        }
    }

    /**
     * 확인 실행이 보여 준 표. 표본은 운영자용·customer 용을 따로 둔다 — 검토자는 실행한 Operator 가 아니다.
     * 둘 중 하나가 null 이면 그 역할에 낼 표본을 모른다.
     */
    // 역할마다 가르기 전에 저장된 표의 sample 은 누구의 Masking 인지 몰라 읽을 때 버린다 — 모르는 칸에 던지면 후보 목록을 읽지 못한다.
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RunTable(String name, List<String> columns, Integer rowCount, List<List<String>> operatorSample,
                           List<List<String>> userSample) {

        /** 그 역할의 표본, 모르면 빈 목록 — 행 수와 컬럼만 보인다. */
        public List<List<String>> sampleFor(boolean operator) {
            List<List<String>> sample = operator ? operatorSample : userSample;
            return sample == null ? List.of() : sample;
        }
    }

    /**
     * 후보를 확인한 실행 한 번(SQ-I28) — 사람이 결정할 때 보는 답변이다(SQ-I33). 답변도 운영자용·customer 용을 따로 둔다.
     * 둘 중 하나가 null 이면 그 역할에 낼 답변을 모른다.
     *
     * @param workflowId 확인 실행의 turn, 모르면 null
     * @param sql        답변이 기댄 SELECT. 이 field 가 생기기 전에 저장된 실행에는 없다(null)
     */
    // 역할마다 가르기 전에 저장된 실행의 answer 는 표와 같은 까닭으로 읽을 때 버린다.
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Run(String workflowId, LocalDateTime at, long millis, String operatorAnswer, String userAnswer,
                      List<RunTable> tables, String sql) {

        public boolean answeredFor(boolean operator) {
            return (operator ? operatorAnswer : userAnswer) != null;
        }

        /** 그 역할의 답변, 모르면 복원 실패 표지 — 원본을 내지 않는다. */
        public String answerFor(boolean operator) {
            String answer = operator ? operatorAnswer : userAnswer;
            return answer == null ? SensitiveMasker.RESTORE_FAILED_MARKER : answer;
        }

        /** 그 역할의 답변을 모르면 SELECT 도 내지 않는다(null) — 조건에 그 역할에 가릴 값이 들어 있을 수 있다. */
        public String sqlFor(boolean operator) {
            return answeredFor(operator) ? sql : null;
        }
    }

    /** 고쳐 쓴 이어 묻기가 기댄 대화 한 줄(SQ-I39). */
    public record ConversationTurn(String role, String text) {
    }

    /**
     * 결정 하나(SQ-I34).
     *
     * @param decision {@code APPROVE} · {@code REJECT} · {@code RECONSIDER}
     * @param checks   검수 체크마다 {@code pass}/{@code fail}
     * @param askers   그때 본 질문한 사람 수
     * @param score    그때 본 질문 평가
     * @param runAt    그때 본 답변을 낸 실행의 시각
     * @param judged   그때 에이전트가 낸 평가 전체 — 사람의 결정과 견주는 회귀 데이터다(SQ-I42)
     */
    public record Decision(String by, LocalDateTime at, String decision, Map<String, String> checks, String comment,
                           int askers, Integer score, LocalDateTime runAt, Judgement judged) {
    }

    /**
     * 사람이 결정할 문장(SQ-I33).
     *
     * @param original    날짜를 바꿨으면 바꾸기 전 문장
     * @param conversation 고쳐 쓴 이어 묻기가 기댄 앞선 대화, 아니면 빈 목록
     * @param askers      후보가 될 때 물은 서로 다른 사람 수 — 내보이거나 견줄 때는 {@link #askersWithout} 로 센다
     * @param askerUserIds 후보가 될 때 물은 사람들 — 물은 사람 장부는 창 밖으로 밀려난 사람을 버리므로 후보가 따로 쥔다.
     *                     검토자에게 보이지 않는다(SQ-I40). 이 field 가 생기기 전에 저장된 후보에는 없다(null)
     * @param authorUserId 문장을 입력한 사람 — 검토자에게 보이지 않는다(SQ-I40)
     * @param authoredOn  입력한 사람이 그 문장을 친 날 — 수확이 옮기지 않는다. 이 field 가 생기기 전에 저장된 후보에는 없다(null)
     * @param lastAskedOn 누구든 마지막으로 같은 문장을 물은 날 — 수확마다 앞으로 옮겨진다(SQ-I29)
     */
    public record Candidate(String id, Kind kind, String sentence, String original, boolean rewritten,
                            List<ConversationTurn> conversation, int askers, List<String> askerUserIds,
                            String authorUserId, LocalDate authoredOn, LocalDate lastAskedOn, Judgement judgement,
                            Run run, State state, List<Decision> decisions, LocalDateTime createdAt) {

        /**
         * 누군가는 답변을 보고 결정할 수 있는 대기 후보인가. 어느 역할의 답변도 모르는 대기 후보(역할마다 가르기 전에 저장된 것)는
         * 아무도 결정할 수 없다 — 대기 자리를 차지하지 않고, 같은 문장을 다시 확인하면 그것이 대신한다.
         */
        public boolean awaitsDecision() {
            return state == State.AWAITING && (answeredFor(true) || answeredFor(false));
        }

        /** 그 역할에 낼 확인 실행의 답변이 있는가 — 없으면 그 사람 앞에 세우지 않고 결정도 받지 않는다(SQ-I33). */
        public boolean answeredFor(boolean operator) {
            return run != null && run.answeredFor(operator);
        }

        public Candidate withState(State s, List<Decision> d) {
            return new Candidate(id, kind, sentence, original, rewritten, conversation, askers, askerUserIds,
                    authorUserId, authoredOn, lastAskedOn, judgement, run, s, d, createdAt);
        }

        /** 제외한 사람을 뺀 물은 사람 수(SQ-I41). 물은 사람을 모르는 옛 후보는 저장된 수 그대로다. */
        public int askersWithout(Collection<String> excluded) {
            return askerUserIds == null ? askers
                    : (int) askerUserIds.stream().distinct().filter(u -> !excluded.contains(u)).count();
        }

        public Candidate withLastAskedOn(LocalDate d) {
            return new Candidate(id, kind, sentence, original, rewritten, conversation, askers, askerUserIds,
                    authorUserId, authoredOn, d, judgement, run, state, decisions, createdAt);
        }
    }

    /** 장부에 남은 한 번의 판정 — 문장이 어디까지 갔고 왜 멈췄나(SQ-I42). */
    public record Verdict(LocalDateTime at, String fate, Judgement judged, int askers) {
    }

    /** 자동 탈락에 대한 사람의 평가(SQ-I43) — {@code RIGHT}: 맞게 걸렀다, {@code WRONG}: 잘못 걸렀다. */
    public record HumanEval(String by, LocalDateTime at, String verdict, String comment) {
    }

    /**
     * 문장 장부의 한 줄(SQ-I42) — 게이트에 건 문장 하나의 판정 이력이다. 후보가 되든 걸러지든 남는다.
     *
     * @param id        고른 문장(날짜를 바꾸기 전)의 지문
     * @param sentence  날짜를 바꾼 뒤 문장, 바꿀 수 없어 버려졌으면 null
     * @param original  날짜를 바꾸기 전 문장이 {@code sentence} 와 다를 때만
     * @param askerKey  물은 사람 수를 세는 장부의 키
     * @param verdicts  판정이 바뀔 때마다 하나씩 더해진다 — 지우지 않는다
     */
    public record LedgerEntry(String id, Kind kind, String raw, String sentence, String original, boolean rewritten,
                              List<ConversationTurn> conversation, String askerKey, String authorUserId,
                              LocalDate lastAskedOn, List<Verdict> verdicts, List<HumanEval> evals) {

        public Verdict last() {
            return verdicts == null || verdicts.isEmpty() ? null : verdicts.get(verdicts.size() - 1);
        }
    }

    /** 수확 시간의 한 줄 — 요일(1=월 … 7=일)마다 시간대. {@code to} 가 {@code from} 보다 이르면 다음 날로 넘어간다. */
    public record Window(Set<Integer> days, String from, String to) {
    }

    /**
     * @param windows           비어 있으면 스케줄로 수확하지 않는다(SQ-I38)
     * @param intervalHours     마지막 수확을 시작한 뒤 다시 시작하기까지의 시간
     * @param maxVerifications  한 수확의 확인 실행 상한(SQ-I28)
     */
    public record Schedule(List<Window> windows, int intervalHours, int maxVerifications) {
        public static final Schedule NONE = new Schedule(List.of(), DEFAULT_INTERVAL_HOURS, DEFAULT_MAX_VERIFICATIONS);
    }

    /**
     * 수확 한 번이 무엇을 읽고 어디서 얼마나 빠졌는지(SQ-C6). 재료가 0개인 이유를 이 기록 없이는 답할 수 없다.
     *
     * @param status  {@code RUNNING} · {@code DONE} · {@code FAILED}
     * @param dryRun  후보도 확인 실행도 만들지 않은 시험 실행
     * @param reason  실패했으면 그 사유, 아니면 null
     * @param counts  단계별 건수 — 키는 {@link HarvestReport} 의 상수
     * @param holder  도는 중인 기록을 쓴 수확의 lease 소유자. 끝난 기록과 이 칸이 생기기 전의 기록은 null
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Report(LocalDateTime at, boolean dryRun, String status, String reason,
                         Map<String, Integer> counts, List<Outcome> outcomes, LeaseService.Owner holder) {
    }

    /** @param fate 고른 문장이 어떻게 됐나 — {@link HarvestReport} 의 행방 상수 */
    public record Outcome(Kind kind, String sentence, String original, int askers, String fate) {
    }

    private final TextStoreService textStoreService;
    private final UniverseConfigRepository universeConfigRepository;

    /**
     * 저장된 값이 있는데 읽을 수 없다 — 없는 것과 다르다(SQ-C6). 빈 것으로 읽고 이어 쓰면 그 안의 표시·결정이 사라지고, 제외한
     * 사람의 turn 이 읽힌다. 수확과 결정은 이걸로 멈춘다(SQ-I29).
     */
    public static final class Unreadable extends IllegalStateException {
        Unreadable(String what, Long universeId, Throwable cause) {
            super(what + "을(를) 읽을 수 없다: universeId=" + universeId, cause);
        }
    }

    // ── 칸 수 ─────────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public Slots slotsOf(Long universeId) {
        if (universeId == null) return Slots.NONE;
        return universeConfigRepository.findById(universeId).map(UtteranceDrawStore::slotsOf).orElse(Slots.NONE);
    }

    /** 둘 다 0 이면 칸을 비운다 — 끈 것과 처음부터 안 켠 것이 같은 모습이다. 범위 검사는 부르는 쪽이 한다. */
    @Transactional
    public void saveSlots(Long universeId, Slots slots) {
        boolean on = slots.any();
        universeConfigRepository.editRow(universeId, row -> {
            row.setUtteranceDrawSimple(on ? slots.simple() : null);
            row.setUtteranceDrawCompound(on ? slots.compound() : null);
            row.setUtteranceDrawOperatorUserId(on ? slots.operatorUserId() : null);
        });
    }

    private static Slots slotsOf(UniverseConfig row) {
        Integer simple = row.getUtteranceDrawSimple();
        Integer compound = row.getUtteranceDrawCompound();
        if (simple == null && compound == null) return Slots.NONE;
        if ((simple != null && simple < 0) || (compound != null && compound < 0)) {
            throw new Unreadable("발화 뽑기 칸 수", row.getUniverseId(), null);
        }
        String operator = row.getUtteranceDrawOperatorUserId();
        return new Slots(clamp(simple == null ? 0 : simple), clamp(compound == null ? 0 : compound),
                operator == null || operator.isBlank() ? null : operator);
    }

    // ── 후보 ──────────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<Candidate> candidatesOf(Long universeId) {
        String body = read(universeId, CANDIDATES_FIELD);
        if (body == null) return List.of();
        try {
            List<Candidate> list = DATES.readValue(body, new TypeReference<List<Candidate>>() { });
            return list == null ? List.of() : list;
        } catch (Exception e) {
            throw new Unreadable("발화 뽑기 후보", universeId, e);
        }
    }

    @Transactional
    public void saveCandidates(Long universeId, List<Candidate> candidates) {
        try {
            write(universeId, CANDIDATES_FIELD, candidates.isEmpty() ? null : DATES.writeValueAsString(candidates));
        } catch (Exception e) {
            throw new IllegalStateException("발화 뽑기 후보를 쓸 수 없다: universeId=" + universeId, e);
        }
    }

    /** 칸 수만큼 뽑힐 수 있는 문장 — 승인한 후보뿐이다(SQ-I32). */
    @Transactional(readOnly = true)
    public List<String> approvedSentences(Long universeId, Kind kind) {
        return candidatesOf(universeId).stream()
                .filter(c -> c.state() == State.APPROVED && c.kind() == kind)
                .map(Candidate::sentence)
                .toList();
    }

    // ── 예시 · 수확 시간 ──────────────────────────────────────────────────────

    /** 질문 평가가 읽는, Universe 가 둔 좋은 질문 예시(SQ-I35). */
    @Transactional(readOnly = true)
    public List<String> examplesOf(Long universeId) {
        String body = read(universeId, EXAMPLES_FIELD);
        List<String> out = new ArrayList<>();
        if (body == null) return out;
        try {
            JsonMappers.DEFAULT.readTree(body).forEach(n -> out.add(n.asText()));
        } catch (Exception e) {
            throw new Unreadable("좋은 질문 예시", universeId, e);
        }
        return out;
    }

    /**
     * 질문 평가가 읽는 예시(SQ-I35).
     *
     * @param good    운영자가 둔 예시, 승인된 후보, 사람이 "남겼어야 한다"고 한 탈락 문장
     * @param leftOut 낮은 평가로 걸러진 것을 사람이 "거른 게 맞다"고 한 문장
     */
    public record RatingExamples(List<String> good, List<String> leftOut) {
    }

    /** 사람의 승인과 자동 탈락에 단 평가가 평가의 기준이 된다 — 한 문장에 평가가 여럿이면 마지막 것을 따른다(SQ-I43). */
    @Transactional(readOnly = true)
    public RatingExamples examplesForRating(Long universeId) {
        Set<String> good = new LinkedHashSet<>(examplesOf(universeId));
        candidatesOf(universeId).stream().filter(c -> c.state() == State.APPROVED).map(Candidate::sentence)
                .forEach(good::add);
        Set<String> leftOut = new LinkedHashSet<>();
        for (LedgerEntry e : ledgerOf(universeId)) {
            if (e.evals() == null || e.evals().isEmpty()) continue;
            String verdict = e.evals().get(e.evals().size() - 1).verdict();
            String sentence = e.sentence() != null ? e.sentence() : e.raw();
            if ("WRONG".equals(verdict)) {
                good.add(sentence);
            } else if ("RIGHT".equals(verdict) && e.last() != null && HarvestReport.LOW_SCORE.equals(e.last().fate())) {
                // 겹침·날짜·확인 실행으로 걸러진 것이 맞다는 평가는 그 문장이 물을 만한지에 대해 말하지 않는다
                leftOut.add(sentence);
            }
        }
        leftOut.removeAll(good);
        return new RatingExamples(new ArrayList<>(good), new ArrayList<>(leftOut));
    }

    @Transactional
    public void saveExamples(Long universeId, List<String> examples) {
        ArrayNode arr = JsonMappers.DEFAULT.createArrayNode();
        examples.stream().map(String::trim).filter(e -> !e.isEmpty()).distinct().forEach(arr::add);
        write(universeId, EXAMPLES_FIELD, arr.isEmpty() ? null : arr.toString());
    }

    @Transactional(readOnly = true)
    public Schedule scheduleOf(Long universeId) {
        if (universeId == null) return Schedule.NONE;
        String body = universeConfigRepository.findById(universeId).map(UniverseConfig::getUtteranceHarvestSchedule)
                .filter(b -> !b.isBlank()).orElse(null);
        if (body == null) return Schedule.NONE;
        try {
            Schedule s = JsonMappers.DEFAULT.readValue(body, Schedule.class);
            return new Schedule(s.windows() == null ? List.of() : s.windows(),
                    s.intervalHours() > 0 ? s.intervalHours() : DEFAULT_INTERVAL_HOURS,
                    s.maxVerifications() > 0 ? s.maxVerifications() : DEFAULT_MAX_VERIFICATIONS);
        } catch (Exception e) {
            throw new Unreadable("수확 시간", universeId, e);
        }
    }

    /** 칸에 들지 않으면 거절한다. 시간대 수·범위 검사는 부르는 쪽이 한다. */
    @Transactional
    public void saveSchedule(Long universeId, Schedule schedule) {
        String json;
        try {
            json = JsonMappers.DEFAULT.writeValueAsString(schedule);
        } catch (Exception e) {
            throw new IllegalStateException("수확 시간을 쓸 수 없다: universeId=" + universeId, e);
        }
        if (Utf8Text.exceedsBytes(json, MAX_SCHEDULE_JSON_BYTES)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "수확 시간이 너무 깁니다. 시간대를 줄여 주세요.");
        }
        universeConfigRepository.editRow(universeId, row -> row.setUtteranceHarvestSchedule(json));
    }

    // ── 제외한 사람 · 읽은 지점 · 물은 사람 장부 · 문장 장부 ─────────────────────

    /** 수확이 읽지 않는 사람(테스터 등) — 같은 질문을 되풀이해도 많이 물은 것으로 세지 않는다(SQ-I41). */
    @Transactional(readOnly = true)
    public List<String> excludedUsersOf(Long universeId) {
        String body = read(universeId, EXCLUDED_FIELD);
        List<String> out = new ArrayList<>();
        if (body == null) return out;
        try {
            JsonMappers.DEFAULT.readTree(body).forEach(n -> out.add(n.asText()));
        } catch (Exception e) {
            throw new Unreadable("제외한 사용자", universeId, e);
        }
        return out;
    }

    @Transactional
    public void saveExcludedUsers(Long universeId, List<String> userIds) {
        ArrayNode arr = JsonMappers.DEFAULT.createArrayNode();
        userIds.stream().map(String::trim).filter(u -> !u.isEmpty()).distinct().forEach(arr::add);
        write(universeId, EXCLUDED_FIELD, arr.isEmpty() ? null : arr.toString());
    }

    /** 마지막으로 끝난 수확의 때 — 시험 실행은 건드리지 않는다(SQ-C6). */
    @Transactional(readOnly = true)
    public LocalDateTime watermarkOf(Long universeId) {
        return config(universeId, UniverseConfig::getUtteranceHarvestWatermarkAt);
    }

    @Transactional
    public void saveWatermark(Long universeId, LocalDateTime at) {
        universeConfigRepository.editRow(universeId, row -> row.setUtteranceHarvestWatermarkAt(at));
    }

    @Transactional(readOnly = true)
    public List<LedgerEntry> ledgerOf(Long universeId) {
        String body = read(universeId, LEDGER_FIELD);
        if (body == null) return List.of();
        try {
            List<LedgerEntry> list = DATES.readValue(body, new TypeReference<List<LedgerEntry>>() { });
            return list == null ? List.of() : list;
        } catch (Exception e) {
            throw new Unreadable("문장 장부", universeId, e);
        }
    }

    @Transactional
    public void saveLedger(Long universeId, List<LedgerEntry> entries) {
        try {
            write(universeId, LEDGER_FIELD, entries.isEmpty() ? null : DATES.writeValueAsString(entries));
        } catch (Exception e) {
            throw new IllegalStateException("문장 장부를 쓸 수 없다: universeId=" + universeId, e);
        }
    }

    // ── 수확 기록 ─────────────────────────────────────────────────────────────

    /** 마지막으로 <b>시작한</b> 수확 — 시험 실행은 세지 않는다. 실패한 수확도 간격을 채운다(SQ-I38). */
    @Transactional(readOnly = true)
    public LocalDateTime lastAttemptOf(Long universeId) {
        return config(universeId, UniverseConfig::getUtteranceHarvestAttemptAt);
    }

    @Transactional
    public void saveLastAttempt(Long universeId, LocalDateTime at) {
        universeConfigRepository.editRow(universeId, row -> row.setUtteranceHarvestAttemptAt(at));
    }

    @Transactional(readOnly = true)
    public Report reportOf(Long universeId) {
        String body = read(universeId, REPORT_FIELD);
        if (body == null) return null;
        try {
            return DATES.readValue(body, Report.class);
        } catch (Exception e) {
            throw new Unreadable("수확 기록", universeId, e);
        }
    }

    @Transactional
    public void saveReport(Long universeId, Report report) {
        try {
            write(universeId, REPORT_FIELD, DATES.writeValueAsString(report));
        } catch (Exception e) {
            // 기록은 수확을 멈출 이유가 아니다.
            log.warn("[StarterQuestion] 수확 기록을 쓸 수 없다: universeId={}", universeId, e);
        }
    }

    private LocalDateTime config(Long universeId, Function<UniverseConfig, LocalDateTime> column) {
        if (universeId == null) return null;
        return universeConfigRepository.findById(universeId).map(column).orElse(null);
    }

    private void write(Long universeId, String field, String body) {
        textStoreService.write(TextStoreEntityType.STARTER_QUESTION_DRAW, String.valueOf(universeId), field, body);
    }

    private String read(Long universeId, String field) {
        if (universeId == null) return null;
        String body = textStoreService.read(TextStoreEntityType.STARTER_QUESTION_DRAW, String.valueOf(universeId), field);
        return body == null || body.isBlank() ? null : body;
    }

    private static int clamp(int n) {
        return Math.max(0, Math.min(n, MAX_SLOTS));
    }
}
