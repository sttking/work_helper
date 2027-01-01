package com.daquv.quvi.service.starterquestion;

import com.daquv.quvi.dto.starterquestion.StarterQuestionBoardDto;
import com.daquv.quvi.dto.starterquestion.UtteranceReviewDto;
import com.daquv.quvi.dto.starterquestion.StarterQuestionGoldCasesDto;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.entity.StarterQuestion;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import com.daquv.quvi.service.eval.GoldEvalCaseLookupService;
import com.daquv.quvi.service.eval.GoldEvalCaseLookupService.GoldCase;
import com.daquv.quvi.service.eval.GoldEvalCaseLookupService.GoldPage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

/**
 * 저작 화면이 읽는 두 판 — 문항 목록에 gold 뒷받침을 얹은 것, 그리고 가져올 수 있는 gold 목록.
 *
 * <p>뒷받침은 저장된 참조가 아니라 <b>같은 발화</b>로 되짚은 것이다. 그래서 문구를 한 글자 고치면
 * 표시가 사라지는데, 그것은 결함이 아니라 이 결합 방식의 성질이다.
 *
 * <p>gold 읽기 실패는 문항 목록을 막지 않는다 — 문항을 고치러 온 사람에게 gold 는 곁다리다. 대신 못
 * 읽었다는 사실을 함께 실어 보낸다: 빈 값으로 내려보내면 화면이 "뒷받침 없음" 으로 그린다.
 *
 * <p>함정: <b>여기에 트랜잭션을 걸지 말 것.</b> 그 실패를 여기서 삼키는데, 한 트랜잭션을 공유하면
 * 안쪽 호출의 예외가 그 트랜잭션을 rollback-only 로 표시해 정상 응답이 커밋에서 터진다
 * ({@code UnexpectedRollbackException}). 조립뿐이라 한 트랜잭션으로 묶을 이유도 없다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StarterQuestionAuthoringViewService {

    /** 화면이 쪽 크기를 안 보냈을 때. 한 줄이 문장이라 스무 줄이 한 화면에 읽히는 상한이다. */
    private static final int GOLD_PAGE_DEFAULT = 20;

    /** 화면이 보낸 쪽 크기의 상한. 이 표면으로 전체를 한 번에 긁는 호출을 막는다. */
    private static final int GOLD_PAGE_MAX = 100;
    // 사용자 목록에 올리는 최소 결정 수(SQ-C8). 3 이냐 5 냐는 아직 정하지 않았다.
    static final int MIN_DECIDED_FOR_LISTING = 3;

    private final StarterQuestionService starterQuestionService;
    private final GoldEvalCaseLookupService goldEvalCaseLookupService;
    private final UtteranceDrawStore utteranceDrawStore;
    private final StarterOperatorCheck operatorCheck;
    private final LeaseService leaseService;

    public StarterQuestionBoardDto board(Long universeId) {
        List<StarterQuestion> questions = starterQuestionService.listAll(universeId);

        Map<String, GoldCase> gold = Map.of();
        boolean goldUnavailable = false;
        if (!questions.isEmpty()) {
            try {
                gold = goldEvalCaseLookupService.byQuestion(universeId,
                        questions.stream().map(StarterQuestion::getQuestion).toList());
            } catch (Exception e) {
                log.warn("[StarterQuestion] gold 뒷받침 조회 실패 — 문항만 내보낸다: universeId={}",
                        universeId, e);
                goldUnavailable = true;
            }
        }

        Map<String, GoldCase> matched = gold;
        List<StarterQuestionBoardDto.Row> rows = questions.stream()
                .map(q -> new StarterQuestionBoardDto.Row(q.getStarterQuestionId(), q.getQuestion(),
                        q.getSortOrder(), q.isActive(), supportOf(matched.get(q.getQuestion()))))
                .toList();

        return new StarterQuestionBoardDto(rows, StarterQuestion.MAX_PER_UNIVERSE,
                StarterQuestion.MAX_LENGTH, goldUnavailable, starterQuestionService.goldDrawOf(universeId),
                StarterQuestion.MAX_GOLD_DRAW, drawCandidates(universeId, questions), utteranceDraw(universeId));
    }

    private StarterQuestionBoardDto.UtteranceDraw utteranceDraw(Long universeId) {
        UtteranceDrawStore.Slots slots = readable(() -> utteranceDrawStore.slotsOf(universeId), null);
        List<UtteranceDrawStore.Candidate> all = readable(() -> utteranceDrawStore.candidatesOf(universeId), null);
        return new StarterQuestionBoardDto.UtteranceDraw(slots == null ? null : slots.simple(),
                slots == null ? null : slots.compound(), UtteranceDrawStore.MAX_SLOTS,
                all == null ? null : (int) all.stream().filter(UtteranceDrawStore.Candidate::awaitsDecision).count(),
                all == null ? null : count(all, UtteranceDrawStore.State.APPROVED),
                all == null ? null : count(all, UtteranceDrawStore.State.REJECTED), slots == null ? null : slots.operatorUserId(),
                slots != null && slots.any() ? operatorCheck.operatorRefusal(slots.operatorUserId(), universeId) : null);
    }

    // 화면은 그린다 — 읽지 못한 값이 화면 전체를 막지 않게 한다. 수확과 결정은 같은 값에서 멈추므로 덮어쓰이지 않는다.
    // 칸 수·수확 시간·예시·후보·제외한 사용자·문장 장부처럼 비어 있는 것과 다른 값은 unreadable 로 null 을 받아 모름으로 내보낸다(SQ-C5 · SQ-C6).
    private static <T> T readable(Supplier<T> read, T unreadable) {
        try {
            return read.get();
        } catch (UtteranceDrawStore.Unreadable e) {
            log.warn("[StarterQuestion] {} — 화면은 이 값 없이 그린다", e.getMessage());
            return unreadable;
        }
    }

    /** 수확의 질문 평가가 보는 예시(SQ-I35 · SQ-I43). 읽지 못하면 {@code null} — 비어 있는 것과 다르다. */
    public UtteranceDrawStore.RatingExamples ratingExamples(Long universeId) {
        return readable(() -> utteranceDrawStore.examplesForRating(universeId), null);
    }

    private static int count(List<UtteranceDrawStore.Candidate> all, UtteranceDrawStore.State state) {
        return (int) all.stream().filter(c -> c.state() == state).count();
    }

    public UtteranceReviewDto review(Long universeId) {
        return review(universeId, null, null);
    }

    /**
     * 검토 화면이 읽는 것 — 대기 후보와 근거, 결정한 후보, 설정, 마지막 수확, 질문 잘하는 사용자(SQ-C6 · SQ-C8).
     *
     * @param from 사용자 목록이 세는 기간의 첫날(포함), {@code null} 이면 처음부터. 다른 판은 기간을 타지 않는다
     * @param to   그 끝날(포함), {@code null} 이면 끝까지
     */
    public UtteranceReviewDto review(Long universeId, LocalDate from, LocalDate to) {
        UtteranceDrawStore.Slots slots = readable(() -> utteranceDrawStore.slotsOf(universeId), null);
        UtteranceDrawStore.Schedule schedule = readable(() -> utteranceDrawStore.scheduleOf(universeId), null);
        List<String> examples = readable(() -> utteranceDrawStore.examplesOf(universeId), null);
        List<String> excluded = readable(() -> utteranceDrawStore.excludedUsersOf(universeId), null);
        Set<String> excludedIds = excluded == null ? null : new HashSet<>(excluded);
        List<UtteranceDrawStore.Candidate> all = readable(() -> utteranceDrawStore.candidatesOf(universeId), null);
        List<UtteranceDrawStore.LedgerEntry> ledger = readable(() -> utteranceDrawStore.ledgerOf(universeId), null);
        // 확인 실행의 답변·표본은 역할마다 따로 남아 있다 — 여는 사람의 역할 것을 낸다. 관리 화면 묶음에 들지 않는 자리라
        // Masking Exception 이 없다.
        boolean operator = MaskingViewer.currentIsOperator();
        List<UtteranceReviewDto.Awaiting> awaiting = all == null ? null : all.stream()
                .filter(c -> c.awaitsDecision() && c.answeredFor(operator))
                // 많이 물은 것부터(SQ-C6), 같거나 제외한 사용자를 몰라 셀 수 없으면 높게 평가된 것부터
                .sorted(Comparator.comparingInt((UtteranceDrawStore.Candidate c) ->
                                excludedIds == null ? 0 : c.askersWithout(excludedIds)).reversed()
                        .thenComparing(Comparator.comparingInt((UtteranceDrawStore.Candidate c) ->
                                c.judgement() == null ? 0 : c.judgement().score()).reversed()))
                .map(c -> UtteranceReviewDto.awaitingOf(c, excludedIds, operator))
                .toList();
        List<String> withheld = all == null ? null : all.stream()
                .filter(c -> c.awaitsDecision() && !c.answeredFor(operator))
                .map(UtteranceDrawStore.Candidate::id).toList();
        List<UtteranceReviewDto.Decided> approved = all == null ? null
                : all.stream().filter(c -> c.state() == UtteranceDrawStore.State.APPROVED)
                .map(c -> UtteranceReviewDto.decidedOf(c, excludedIds)).toList();
        List<UtteranceReviewDto.Decided> rejected = all == null ? null
                : all.stream().filter(c -> c.state() == UtteranceDrawStore.State.REJECTED)
                .map(c -> UtteranceReviewDto.decidedOf(c, excludedIds)).toList();
        UtteranceReviewDto.Settings settings = new UtteranceReviewDto.Settings(slots == null ? null : slots.simple(),
                slots == null ? null : slots.compound(), UtteranceDrawStore.MAX_SLOTS,
                slots == null ? null : slots.operatorUserId(),
                slots != null && slots.any() ? operatorCheck.operatorRefusal(slots.operatorUserId(), universeId) : null,
                schedule == null ? null : UtteranceReviewDto.scheduleOf(schedule), examples,
                UtteranceDrawStore.QUEUE_LIMIT, excluded);
        // 읽은 지점은 시험 실행이 아닌 수확이 끝날 때만 옮겨진다 — 그 수확의 시각이다(SQ-I42)
        boolean reportUnreadable = false;
        StarterQuestionBoardDto.Report report = null;
        try {
            report = reportOf(universeId);
        } catch (UtteranceDrawStore.Unreadable e) {
            log.warn("[StarterQuestion] {} — 화면은 이 값 없이 그린다", e.getMessage());
            reportUnreadable = true;
        }
        return new UtteranceReviewDto(settings, report, reportUnreadable, utteranceDrawStore.watermarkOf(universeId),
                awaiting, withheld, approved, rejected,
                all == null ? null : usersOf(all, excludedIds == null ? Set.of() : excludedIds, from, to),
                ledger == null ? null : filteredOf(ledger), ledger == null || all == null ? null : statsOf(ledger, all));
    }

    // 자동 탈락 — 후보가 되지 못하고 멈춘 문장. 예산·대기 때문에 못 간 것은 탈락이 아니다. 아직 평가받지 않은 것부터.
    private static final Set<String> FILTERED_FATES = Set.of("LOW_SCORE", "POOL_DUPLICATE", "DATE_DROPPED", "VERIFY_FAILED");

    static List<UtteranceReviewDto.Filtered> filteredOf(List<UtteranceDrawStore.LedgerEntry> ledger) {
        return ledger.stream()
                .filter(e -> e.last() != null && FILTERED_FATES.contains(e.last().fate()))
                .map(UtteranceReviewDto::filteredOf)
                .sorted(Comparator.comparing((UtteranceReviewDto.Filtered f) -> !f.evals().isEmpty())
                        .thenComparing(UtteranceReviewDto.Filtered::at, Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
    }

    /** 프롬프트 버전·모델별로 사람의 평가와 결정을 센다 — 판정을 낸 쪽을 모르는 오래된 기록은 빈 버전으로 묶인다. */
    static List<UtteranceReviewDto.PromptStat> statsOf(List<UtteranceDrawStore.LedgerEntry> ledger,
                                                       List<UtteranceDrawStore.Candidate> candidates) {
        Map<String, int[]> by = new LinkedHashMap<>();
        BiFunction<String, String, int[]> slot = (v, m) ->
                by.computeIfAbsent((v == null ? "" : v) + "\u0000" + (m == null ? "" : m), k -> new int[4]);
        for (UtteranceDrawStore.LedgerEntry e : ledger) {
            if (e.last() == null || e.last().judged() == null || !FILTERED_FATES.contains(e.last().fate())
                    || e.evals() == null || e.evals().isEmpty()) {
                continue;
            }
            UtteranceDrawStore.HumanEval latest = e.evals().get(e.evals().size() - 1);
            int[] c = slot.apply(e.last().judged().promptVersion(), e.last().judged().model());
            c["RIGHT".equals(latest.verdict()) ? 0 : 1]++;
        }
        for (UtteranceDrawStore.Candidate c : candidates) {
            if (c.judgement() == null || (c.state() != UtteranceDrawStore.State.APPROVED && c.state() != UtteranceDrawStore.State.REJECTED)) {
                continue;
            }
            slot.apply(c.judgement().promptVersion(), c.judgement().model())[c.state() == UtteranceDrawStore.State.APPROVED ? 2 : 3]++;
        }
        List<UtteranceReviewDto.PromptStat> out = new ArrayList<>();
        by.forEach((k, n) -> {
            String[] parts = k.split("\u0000", -1);
            out.add(new UtteranceReviewDto.PromptStat(parts[0].isEmpty() ? null : parts[0],
                    parts.length > 1 && !parts[1].isEmpty() ? parts[1] : null, n[0], n[1], n[2], n[3]));
        });
        return out;
    }

    /** 승인이 많은 사용자 — 결정이 끝난 후보가 일정 수 이상인 사람만, 위쪽만(SQ-C8). */
    static List<UtteranceReviewDto.UserRow> usersOf(List<UtteranceDrawStore.Candidate> all) {
        return usersOf(all, Set.of(), null, null);
    }

    static List<UtteranceReviewDto.UserRow> usersOf(List<UtteranceDrawStore.Candidate> all, Set<String> excluded,
                                                    LocalDate from, LocalDate to) {
        Map<String, List<UtteranceDrawStore.Candidate>> byAuthor = all.stream()
                .filter(c -> c.authorUserId() != null && authoredWithin(c, from, to))
                .collect(Collectors.groupingBy(UtteranceDrawStore.Candidate::authorUserId));
        List<UtteranceReviewDto.UserRow> rows = new ArrayList<>();
        byAuthor.forEach((user, list) -> {
            int approved = count(list, UtteranceDrawStore.State.APPROVED);
            int rejected = count(list, UtteranceDrawStore.State.REJECTED);
            if (approved + rejected < MIN_DECIDED_FOR_LISTING) return;
            double mean = list.stream().filter(c -> c.judgement() != null).mapToInt(c -> c.judgement().score()).average().orElse(0);
            rows.add(new UtteranceReviewDto.UserRow(user, list.size(), approved, rejected, Math.round(mean * 10) / 10.0,
                    excluded.contains(user)));
        });
        rows.sort(Comparator.comparingInt(UtteranceReviewDto.UserRow::approved).reversed()
                .thenComparing(Comparator.comparingDouble(UtteranceReviewDto.UserRow::meanScore).reversed()));
        return rows.stream().limit(20).toList();
    }

    // 쓴 날은 입력한 사람이 그 문장을 친 날이다 — 후보가 된 날(수확한 날)로 세면 같은 질문이 수확 주기만큼 늦게 잡히고, 마지막으로
    // 물은 날로 세면 누가 다시 물을 때마다 그 후보가 뒤 기간으로 옮겨 간다. 그 날이 없는 옛 후보만 후보가 된 날로 센다.
    // 기간을 주면 날을 모르는 후보는 세지 않는다.
    private static boolean authoredWithin(UtteranceDrawStore.Candidate c, LocalDate from, LocalDate to) {
        if (from == null && to == null) {
            return true;
        }
        LocalDate on = c.authoredOn() != null ? c.authoredOn()
                : c.createdAt() != null ? c.createdAt().toLocalDate() : null;
        return on != null && (from == null || !on.isBefore(from)) && (to == null || !on.isAfter(to));
    }

    private StarterQuestionBoardDto.Report reportOf(Long universeId) {
        UtteranceDrawStore.Report r = utteranceDrawStore.reportOf(universeId);
        if (r == null) {
            return null;
        }
        // 수확은 lease 를 쥔 동안만 돈다 — 도는 중이라고 적혔는데 그 기록을 쓴 소유자가 쥐고 있지 않으면 그 수확은 끝나지 못하고 끊긴
        // 것이다. 적힌 지 얼마나 됐는지로 가르면 긴 수확이 도는 중에 실패로 보이고, 누가 쥐었든 쥐었는지로 가르면 다른 Universe 의 수확이
        // 도는 동안 끊긴 수확이 도는 중으로 보인다. 소유자가 적히기 전의 기록만 누가 쥐었든으로 가른다.
        boolean stale = "RUNNING".equals(r.status()) && !(r.holder() == null
                ? leaseService.isHeld(SchedulerLock.LOCK_STARTER_HARVEST)
                : leaseService.isHeldBy(SchedulerLock.LOCK_STARTER_HARVEST, r.holder()));
        return new StarterQuestionBoardDto.Report(r.at(), r.dryRun(), stale ? "FAILED" : r.status(),
                stale ? "interrupted" : r.reason(), r.counts() == null ? Map.of() : r.counts(),
                r.outcomes() == null ? List.of() : r.outcomes().stream()
                        .map(c -> new StarterQuestionBoardDto.Candidate(c.kind().name(), c.sentence(), c.original(),
                                c.askers(), c.fate()))
                        .toList());
    }

    /** 채팅 화면이 뽑는 것과 같은 규칙으로 센다({@link StarterQuestionChatViewService}). 못 읽으면 {@code null}. */
    private Integer drawCandidates(Long universeId, List<StarterQuestion> questions) {
        Set<String> taken = new HashSet<>();
        questions.forEach(q -> taken.add(q.getQuestion().trim()));
        try {
            return (int) goldEvalCaseLookupService.drawCandidates(universeId).stream()
                    .map(GoldCase::question)
                    .filter(q -> q != null && !q.isBlank() && !taken.contains(q.trim()))
                    .map(String::trim)
                    .distinct()
                    .count();
        } catch (Exception e) {
            log.warn("[StarterQuestion] 뽑기 후보 조회 실패: universeId={}", universeId, e);
            return null;
        }
    }

    /**
     * 가져올 수 있는 gold 한 쪽. 여기서 실패는 삼키지 않는다 — 이 목록을 여는 행위 자체가 "gold 에서
     * 고르겠다" 이므로, 빈 목록으로 내려가면 gold 가 없는 범위와 구별되지 않는다.
     *
     * <p>쪽 크기와 자리의 판정은 여기 있다. 화면은 안 보내도 되고(기본값), 터무니없이 큰 값을 보내도
     * 상한에 눌린다 — 그 판정을 화면에 두면 채널마다 다른 쪽이 나온다.
     *
     * @param offset {@code null} 이거나 음수면 첫 쪽
     * @param limit  {@code null} 이면 기본값
     */
    public StarterQuestionGoldCasesDto goldCases(Long universeId, Integer offset,
            Integer limit) {
        int size = Math.min(limit == null || limit <= 0 ? GOLD_PAGE_DEFAULT : limit, GOLD_PAGE_MAX);
        int from = offset == null || offset < 0 ? 0 : offset;

        // 문항은 다듬어 저장된다 — gold 쪽도 다듬어야 앞뒤 공백만 다른 gold 가 "아직 없음" 으로 보이지 않는다
        Set<String> taken = new HashSet<>(starterQuestionService.listAll(universeId).stream()
                .map(q -> q.getQuestion().trim()).toList());

        GoldPage page = goldEvalCaseLookupService.pageOf(universeId, from, size);
        List<StarterQuestionGoldCasesDto.Item> items = page.cases().stream()
                .map(c -> new StarterQuestionGoldCasesDto.Item(c.evalCaseId(), c.displayNo(),
                        c.question(), c.lastRunPassed(),
                        c.question() != null && taken.contains(c.question().trim())))
                .toList();

        // 요청한 자리가 아니라 내준 자리를 돌려준다 — 끝을 넘겨 물으면 화면이 그 사실을 알아야
        // "다음" 이 다시 같은 쪽을 부르는 일이 안 생긴다.
        return new StarterQuestionGoldCasesDto(items, page.total(),
                Math.min(from, page.total()), size);
    }

    private static StarterQuestionBoardDto.GoldSupport supportOf(GoldCase gold) {
        return gold == null ? null : new StarterQuestionBoardDto.GoldSupport(
                gold.evalCaseId(), gold.displayNo(), gold.lastRunPassed());
    }
}
