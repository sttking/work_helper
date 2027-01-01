package com.daquv.quvi.service.starterquestion;

import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.entity.StarterQuestion;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.StarterQuestionRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.eval.GoldEvalCaseLookupService;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 빈 채팅 화면이 내보이는 첫 질문들의 단일 자리. 읽는 쪽(채팅)과 고치는 쪽(범위 화면)이 같은 규칙을
 * 지나게 하려고 게이트를 여기 둔다.
 *
 * <p><b>읽기는 fail-soft, 쓰기는 fail-closed.</b> 읽기가 던지면 배정 없는 계정에게 빈 화면 대신
 * 에러가 뜨는데, 이 목록은 화면 장식이라 없다고 대화가 막힐 이유가 없다. 반대로 쓰기는 남의 범위에
 * 문항을 심는 일이라 {@link UniverseScopeGuard} 를 지난다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StarterQuestionService {

    // 수확이 읽는 창과 같은 길이 — 그보다 오래된 장부 줄은 버린다(SQ-I42).
    private static final int LEDGER_DAYS = 90;

    private final StarterQuestionRepository repository;
    private final TextStoreService textStoreService;
    private final SettingService settingService;
    private final UniverseScopeGuard scopeGuard;
    private final GoldEvalCaseLookupService goldEvalCaseLookupService;
    private final UtteranceDrawStore utteranceDrawStore;
    private final UniverseRepository universeRepository;
    private final UniverseConfigRepository universeConfigRepository;

    /**
     * 지금 접속한 사람이 볼 목록 — 활성 문항만, 정한 순서대로.
     *
     * <p>범위가 없는 계정은 빈 목록이다(오류가 아니다).
     */
    @Transactional(readOnly = true)
    public List<StarterQuestion> listForCaller() {
        Long universeId = settingService.universeIdOf(AuthContext.getCurrentUserId());
        if (universeId == null) {
            return List.of();
        }
        return repository.findByUniverseIdAndActiveOrderBySortOrderAscStarterQuestionIdAsc(
                universeId, Boolean.TRUE);
    }

    /**
     * 고정 문항 아래에 통과한 gold 를 몇 칸 뽑아 세울지. 정하지 않았으면 0 — 뽑지 않는다.
     *
     * <p>기본값이 없는 이유: 제품은 문항을 심지 않는다(SQ-I5). 뽑힌 질문도 사람 앞에 서는 문장이라, 그 범위를 맡은
     * 사람이 켜야 선다.
     */
    @Transactional(readOnly = true)
    public int goldDrawOf(Long universeId) {
        if (universeId == null) {
            return 0;
        }
        Integer count = universeConfigRepository.findById(universeId)
                .map(UniverseConfig::getStarterQuestionDrawCount).orElse(null);
        return count == null || count < 0 ? 0 : Math.min(count, StarterQuestion.MAX_GOLD_DRAW);
    }

    /** 뽑을 칸 수를 쓴다. 0 은 값을 비운다 — 끈 것과 처음부터 안 켠 것이 같은 모습이다. */
    @Transactional
    public void saveGoldDraw(Long universeId, Integer count) {
        scopeGuard.requireUniverse(universeId);
        if (count == null || count < 0 || count > StarterQuestion.MAX_GOLD_DRAW) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "뽑을 칸 수는 0 부터 " + StarterQuestion.MAX_GOLD_DRAW + " 까지입니다.");
        }
        universeConfigRepository.editRow(universeId, row -> row.setStarterQuestionDrawCount(count == 0 ? null : count));
    }

    /** 발화 뽑기의 단순·복합 칸 수를 쓴다. 둘 다 0 이면 칸을 지운다. 저장한 사람이 확인 실행의 Operator 가 된다(SQ-I28). */
    @Transactional
    public void saveUtteranceDraw(Long universeId, Integer simple, Integer compound) {
        scopeGuard.requireUniverse(universeId);
        for (Integer n : new Integer[]{simple, compound}) {
            if (n == null || n < 0 || n > UtteranceDrawStore.MAX_SLOTS) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "뽑을 칸 수는 0 부터 " + UtteranceDrawStore.MAX_SLOTS + " 까지입니다.");
            }
        }
        utteranceDrawStore.saveSlots(universeId,
                new UtteranceDrawStore.Slots(simple, compound, AuthContext.getCurrentUserId()));
    }

    /**
     * 후보 하나를 승인하거나 거절한다(SQ-I30 · SQ-C7). 이미 결정된 후보는 다시 결정하지 않는다 — 누가 언제 했는지 말한다.
     *
     * @param checks 검수 체크마다 {@code pass}/{@code fail}. 승인은 일곱 모두 통과, 거절은 하나 이상 걸림(SQ-I34)
     */
    @Transactional
    public void decideCandidate(Long universeId, String candidateId, boolean approve, Map<String, String> checks,
                                String comment) {
        lockCandidates(universeId);
        scopeGuard.requireUniverse(universeId);
        Map<String, String> answers = new LinkedHashMap<>();
        for (String key : UtteranceDrawStore.CHECKS) {
            String v = checks == null ? null : checks.get(key);
            if (!"pass".equals(v) && !"fail".equals(v)) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "검수 체크를 모두 답해야 합니다: " + key);
            }
            answers.put(key, v);
        }
        long fails = answers.values().stream().filter("fail"::equals).count();
        if (approve && fails > 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "걸린 체크가 있어 승인할 수 없습니다.");
        }
        if (!approve && fails == 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "거절하려면 걸린 체크가 하나 이상 있어야 합니다.");
        }
        List<UtteranceDrawStore.Candidate> all = new ArrayList<>(utteranceDrawStore.candidatesOf(universeId));
        int idx = indexOf(all, candidateId);
        UtteranceDrawStore.Candidate c = all.get(idx);
        if (c.state() != UtteranceDrawStore.State.AWAITING) {
            UtteranceDrawStore.Decision last = c.decisions().isEmpty() ? null : c.decisions().get(c.decisions().size() - 1);
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "이미 결정된 후보입니다"
                    + (last == null ? "." : " (" + last.by() + ", " + last.at() + ")."));
        }
        if (!c.answeredFor(MaskingViewer.currentIsOperator())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "확인 실행의 답변을 지금 역할로는 볼 수 없는 후보라 결정할 수 없습니다.");
        }
        List<UtteranceDrawStore.Decision> decisions = new ArrayList<>(c.decisions());
        decisions.add(new UtteranceDrawStore.Decision(AuthContext.getCurrentUserId(), LocalDateTime.now(),
                approve ? "APPROVE" : "REJECT", answers, comment == null || comment.isBlank() ? null : comment.trim(),
                c.askersWithout(utteranceDrawStore.excludedUsersOf(universeId)),
                c.judgement() == null ? null : c.judgement().score(), c.run() == null ? null : c.run().at(),
                c.judgement()));
        all.set(idx, c.withState(approve ? UtteranceDrawStore.State.APPROVED : UtteranceDrawStore.State.REJECTED, decisions));
        utteranceDrawStore.saveCandidates(universeId, all);
    }

    /** 승인하거나 거절한 후보를 다시 대기로 되돌린다. 앞선 결정은 남고, 되돌린 이유는 의견으로 남는다(SQ-I34). */
    @Transactional
    public void reconsiderCandidate(Long universeId, String candidateId, String comment) {
        lockCandidates(universeId);
        scopeGuard.requireUniverse(universeId);
        List<UtteranceDrawStore.Candidate> all = new ArrayList<>(utteranceDrawStore.candidatesOf(universeId));
        int idx = indexOf(all, candidateId);
        UtteranceDrawStore.Candidate c = all.get(idx);
        if (c.state() == UtteranceDrawStore.State.AWAITING) {
            return;
        }
        List<UtteranceDrawStore.Decision> decisions = new ArrayList<>(c.decisions());
        decisions.add(new UtteranceDrawStore.Decision(AuthContext.getCurrentUserId(), LocalDateTime.now(),
                "RECONSIDER", Map.of(), comment == null || comment.isBlank() ? null : comment.trim(),
                c.askersWithout(utteranceDrawStore.excludedUsersOf(universeId)),
                c.judgement() == null ? null : c.judgement().score(), c.run() == null ? null : c.run().at(),
                c.judgement()));
        all.set(idx, c.withState(UtteranceDrawStore.State.AWAITING, decisions));
        utteranceDrawStore.saveCandidates(universeId, all);
    }

    /**
     * 확인 실행을 지난 문장 하나와 그 근거(SQ-I28 · SQ-I33 · SQ-I40).
     *
     * @param original     날짜를 바꾸거나 고쳐 쓰기 전에 친 문장, 그대로면 null
     * @param conversation 고쳐 쓴 이어 묻기가 기댄 앞선 대화, 아니면 빈 목록
     * @param askerUserIds 같은 것을 물은 서로 다른 사람들
     */
    public record VerifiedSentence(UtteranceDrawStore.Kind kind, String sentence, String original, boolean rewritten,
                                   List<UtteranceDrawStore.ConversationTurn> conversation, List<String> askerUserIds,
                                   String authorUserId, LocalDate authoredOn, LocalDate lastAskedOn,
                                   UtteranceDrawStore.Judgement judged, UtteranceDrawStore.Run run) {
    }

    /** 확인 실행을 지난 문장을 대기 후보로 더한다. 사람이 승인하기 전에는 뽑히지 않는다(SQ-I32). @return 후보의 id */
    @Transactional
    public String addCandidate(Long universeId, VerifiedSentence given) {
        lockCandidates(universeId);
        scopeGuard.requireUniverse(universeId);
        VerifiedSentence v = withoutExcludedAskers(universeId, given);
        requireAddable(universeId, v.sentence());
        String id = idOf(v.sentence());
        List<UtteranceDrawStore.Candidate> all = new ArrayList<>(utteranceDrawStore.candidatesOf(universeId));
        // requireAddable 을 지났으니 같은 id 는 아무도 결정할 수 없는 대기 후보뿐이다 — 자리를 넘겨주고 앞선 결정은 남긴다(SQ-I34).
        List<UtteranceDrawStore.Decision> earlier = all.stream().filter(c -> id.equals(c.id()))
                .findFirst().map(UtteranceDrawStore.Candidate::decisions).orElse(List.of());
        all.removeIf(c -> id.equals(c.id()));
        all.add(new UtteranceDrawStore.Candidate(id, v.kind(), v.sentence(), v.original(), v.rewritten(),
                v.conversation(), v.askerUserIds().size(), v.askerUserIds(), v.authorUserId(), v.authoredOn(),
                v.lastAskedOn(), v.judged(), v.run(), UtteranceDrawStore.State.AWAITING, earlier,
                LocalDateTime.now()));
        utteranceDrawStore.saveCandidates(universeId, all);
        return id;
    }

    /** 물은 사람에서 제외한 사람을 뺀다(SQ-I41). 제외한 사람이 친 문장은 수확이 읽지 않는 turn 의 것이라 거절한다. */
    @Transactional(readOnly = true)
    public VerifiedSentence withoutExcludedAskers(Long universeId, VerifiedSentence v) {
        List<String> excluded = utteranceDrawStore.excludedUsersOf(universeId);
        if (excluded.contains(v.authorUserId())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "수확에서 제외한 사용자가 입력한 문장입니다.");
        }
        return new VerifiedSentence(v.kind(), v.sentence(), v.original(), v.rewritten(), v.conversation(),
                v.askerUserIds().stream().filter(u -> !excluded.contains(u)).toList(), v.authorUserId(), v.authoredOn(),
                v.lastAskedOn(), v.judged(), v.run());
    }

    /**
     * 이 문장을 대기 후보로 더할 수 없으면 거절한다 — 어느 상태로든 이미 후보이거나(결정은 다음 수확에도 남는다, SQ-I30), Starter
     * Question 이나 Gold 가 이미 내보이는 문장이거나(SQ-I22), 대기가 한도에 찼다(SQ-I29).
     */
    @Transactional(readOnly = true)
    public void requireAddable(Long universeId, String sentence) {
        List<UtteranceDrawStore.Candidate> all = utteranceDrawStore.candidatesOf(universeId);
        for (UtteranceDrawStore.Candidate c : all) {
            if (c.state() == UtteranceDrawStore.State.AWAITING && !c.awaitsDecision()) {
                continue;
            }
            // 고쳐 쓴 후보의 원문은 견주지 않는다 — 같은 말로 친 다른 대화의 이어 묻기는 다른 질문이다(SQ-I39).
            if (sentence.equals(c.sentence()) || (!c.rewritten() && sentence.equals(c.original()))) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "이미 후보인 문장입니다 (" + c.id() + ", " + c.state() + ").");
            }
        }
        requireNoDuplicate(listAll(universeId), sentence, null);
        if (!goldEvalCaseLookupService.byQuestion(universeId, List.of(sentence)).isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "이미 Gold 의 질문인 문장입니다.");
        }
        long awaiting = all.stream().filter(UtteranceDrawStore.Candidate::awaitsDecision).count();
        if (awaiting >= UtteranceDrawStore.QUEUE_LIMIT) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "대기 후보는 " + UtteranceDrawStore.QUEUE_LIMIT + "개까지입니다.");
        }
    }

    /**
     * 한 수확이 게이트에 건 문장 하나와 멈춘 자리.
     *
     * @param raw      고른 문장(날짜를 바꾸기 전)
     * @param sentence 날짜를 바꾼 뒤 문장, 바꿀 수 없어 멈췄으면 null
     * @param fate     {@link HarvestReport#LEDGER_FATES} 의 하나
     */
    public record HarvestStop(UtteranceDrawStore.Kind kind, String raw, String sentence, boolean rewritten, String fate,
                              UtteranceDrawStore.Judgement judged, int askers, LocalDate lastAskedOn) {
    }

    /**
     * 수확이 게이트에 건 문장마다 멈춘 자리를 장부에 남긴다(SQ-I42). 같은 자리에서 또 멈춘 문장은 이력을 불리지 않고, 사람의 평가는
     * 그대로 둔다. 한 수확이 같은 문장을 여러 번 주면 가장 멀리 간 것만 남긴다. 창보다 오래된 줄은 사람이 평가하지 않았을 때만 버린다.
     */
    @Transactional
    public void recordHarvestStops(Long universeId, List<HarvestStop> stops) {
        lockCandidates(universeId);
        scopeGuard.requireUniverse(universeId);
        LocalDateTime now = LocalDateTime.now();
        Map<String, UtteranceDrawStore.LedgerEntry> ledger = new LinkedHashMap<>();
        utteranceDrawStore.ledgerOf(universeId).forEach(e -> ledger.put(e.id(), e));
        // 단순 질문은 query shape 로 묶여 같은 문장이 두 묶음에서 올 수 있다 — 장부의 줄은 문장 하나라, 먼저 하나로 줄이지 않으면 뒤의
        // DUPLICATE 가 그 문장이 실제로 멈춘 자리를 덮는다.
        Map<String, HarvestStop> furthest = new LinkedHashMap<>();
        for (HarvestStop stop : stops) {
            if (!HarvestReport.LEDGER_FATES.contains(stop.fate())) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "장부에 남기지 않는 행방입니다: " + stop.fate());
            }
            furthest.merge(idOf(stop.raw()), stop, StarterQuestionService::further);
        }
        furthest.forEach((id, stop) -> ledger.merge(id, entryOf(stop, now), StarterQuestionService::stoppedAgain));
        // 나이는 마지막으로 물은 날로도 잰다 — 판정은 행방이 바뀔 때만 더해져, 계속 묻고 같은 자리에서 멈추는 문장은 마지막 판정만
        // 보면 오래돼 방금 남긴 줄이 빠진다.
        LocalDateTime cutoff = now.minusDays(LEDGER_DAYS);
        ledger.values().removeIf(e -> (e.evals() == null || e.evals().isEmpty()) && e.last() != null
                && e.last().at().isBefore(cutoff)
                && (e.lastAskedOn() == null || e.lastAskedOn().isBefore(cutoff.toLocalDate())));
        utteranceDrawStore.saveLedger(universeId, new ArrayList<>(ledger.values()));
    }

    private static HarvestStop further(HarvestStop a, HarvestStop b) {
        HarvestStop kept = HarvestReport.wentFurther(b.fate(), a.fate()) ? b : a;
        LocalDate asked = a.lastAskedOn().isAfter(b.lastAskedOn()) ? a.lastAskedOn() : b.lastAskedOn();
        return new HarvestStop(kept.kind(), kept.raw(), kept.sentence(), kept.rewritten(), kept.fate(), kept.judged(),
                kept.askers(), asked);
    }

    private static UtteranceDrawStore.LedgerEntry entryOf(HarvestStop stop, LocalDateTime now) {
        String raw = stop.raw().trim();
        String sentence = stop.sentence() == null ? null : stop.sentence().trim();
        return new UtteranceDrawStore.LedgerEntry(idOf(raw), stop.kind(), raw, sentence,
                sentence == null || sentence.equals(raw) ? null : raw, stop.rewritten(), List.of(), null, null,
                stop.lastAskedOn(),
                List.of(new UtteranceDrawStore.Verdict(now, stop.fate(), stop.judged(), stop.askers())), List.of());
    }

    // 대화·물은 사람은 앞서 남은 것을 지킨다 — 수확이 지금 주는 줄에는 없다.
    private static UtteranceDrawStore.LedgerEntry stoppedAgain(UtteranceDrawStore.LedgerEntry old,
                                                               UtteranceDrawStore.LedgerEntry next) {
        List<UtteranceDrawStore.Verdict> verdicts = new ArrayList<>(old.verdicts() == null ? List.of() : old.verdicts());
        if (old.last() == null || !old.last().fate().equals(next.last().fate())) {
            verdicts.add(next.last());
        }
        boolean keepOld = next.sentence() == null;
        LocalDate asked = old.lastAskedOn() != null && old.lastAskedOn().isAfter(next.lastAskedOn()) ? old.lastAskedOn()
                : next.lastAskedOn();
        return new UtteranceDrawStore.LedgerEntry(old.id(), next.kind(), next.raw(),
                keepOld ? old.sentence() : next.sentence(), keepOld ? old.original() : next.original(), next.rewritten(),
                old.conversation(), old.askerKey(), old.authorUserId(), asked, verdicts,
                old.evals() == null ? List.of() : old.evals());
    }

    // 함정: 저장된 장부와 후보의 id 가 이 지문이다 — 바꾸면 같은 문장이 새 줄로 서고 앞선 평가·결정과 끊긴다.
    private static String idOf(String raw) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(raw.trim().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // 후보 결정과 장부 평가가 같은 락을 쓴다 — 장부도 Universe 하나에 한 값으로 저장되어, 평가가 읽고-더하고-쓰는 사이에 다른 평가나
    // 수확의 쓰기가 끼면 한쪽이 사라진다.
    // 후보 목록의 조각이 아니라 Universe 행을 잠근다 — 쓰기가 조각을 지우고 새로 넣으므로, 조각 락을 기다리던 쪽은 깨어나서
    // 지워진 행을 만나 목록이 없다고 본다. 잠그지 않으면 동시에 결정한 두 사람이 모두 대기로 읽고, 늦은 쪽은 거절 대신 앞선 결정을
    // 덮거나 저장 오류로 끝난다. 범위 검사보다 먼저인 이유: 앞선 일반 읽기는 REPEATABLE READ(MySQL)에서 뒤따르는 읽기의 스냅숏을
    // 잠금 전 시점에 고정해, 잠근 뒤에도 앞선 결정을 못 본다.
    private void lockCandidates(Long universeId) {
        universeRepository.lockForStarterCandidateDecision(universeId);
    }

    private static int indexOf(List<UtteranceDrawStore.Candidate> all, String id) {
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).id().equals(id)) return i;
        }
        throw new BusinessException(ExceptionMessage.NOT_FOUND, "후보를 찾을 수 없습니다.");
    }

    /** 수확 시간·간격·확인 실행 상한을 쓴다(SQ-I38 · SQ-I28). 읽지 못하는 시간대는 거절한다. */
    @Transactional
    public void saveSchedule(Long universeId, UtteranceDrawStore.Schedule schedule) {
        scopeGuard.requireUniverse(universeId);
        if (schedule.windows().size() > UtteranceDrawStore.MAX_WINDOWS) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "수확 시간대는 " + UtteranceDrawStore.MAX_WINDOWS + "개까지입니다.");
        }
        for (UtteranceDrawStore.Window w : schedule.windows()) {
            if (w.days() == null || w.days().isEmpty() || w.days().stream().anyMatch(d -> d < 1 || d > 7)
                    || HarvestWindow.minutes(w.from()) < 0 || HarvestWindow.minutes(w.to()) < 0
                    || HarvestWindow.minutes(w.from()) == HarvestWindow.minutes(w.to())) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "수확 시간을 읽을 수 없습니다.");
            }
        }
        if (schedule.intervalHours() < 1 || schedule.intervalHours() > 24 * 30 || schedule.maxVerifications() < 1
                || schedule.maxVerifications() > 100) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "간격 또는 확인 실행 상한이 범위를 벗어났습니다.");
        }
        utteranceDrawStore.saveSchedule(universeId, schedule);
    }

    /** 수확이 읽지 않을 사람(SQ-I41). 다음 수확부터 그 사람의 질문은 읽지 않고, 이미 있는 후보의 질문한 사람 수에서도 바로 빠진다. */
    @Transactional
    public void saveExcludedUsers(Long universeId, List<String> userIds) {
        scopeGuard.requireUniverse(universeId);
        if (userIds != null && userIds.size() > 200) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "제외한 사용자는 200명까지입니다.");
        }
        utteranceDrawStore.saveExcludedUsers(universeId, userIds == null ? List.of() : userIds);
    }

    /**
     * 자동으로 걸러진 문장에 대한 사람의 평가를 더한다(SQ-I43). 앞선 평가는 지우지 않는다 — 평가도 이력이다.
     *
     * @param verdict {@code RIGHT}(맞게 걸렀다) · {@code WRONG}(잘못 걸렀다)
     */
    @Transactional
    public void evaluateJudgement(Long universeId, String sentenceId, String verdict, String comment) {
        lockCandidates(universeId);
        scopeGuard.requireUniverse(universeId);
        if (!"RIGHT".equals(verdict) && !"WRONG".equals(verdict)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "평가는 RIGHT 또는 WRONG 이어야 합니다.");
        }
        List<UtteranceDrawStore.LedgerEntry> ledger = new ArrayList<>(utteranceDrawStore.ledgerOf(universeId));
        int idx = -1;
        for (int i = 0; i < ledger.size(); i++) {
            if (ledger.get(i).id().equals(sentenceId)) {
                idx = i;
                break;
            }
        }
        if (idx < 0) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND, "장부에서 문장을 찾을 수 없습니다.");
        }
        UtteranceDrawStore.LedgerEntry e = ledger.get(idx);
        List<UtteranceDrawStore.HumanEval> evals = new ArrayList<>(e.evals() == null ? List.of() : e.evals());
        evals.add(new UtteranceDrawStore.HumanEval(AuthContext.getCurrentUserId(), LocalDateTime.now(), verdict,
                comment == null || comment.isBlank() ? null : comment.trim()));
        ledger.set(idx, new UtteranceDrawStore.LedgerEntry(e.id(), e.kind(), e.raw(), e.sentence(), e.original(), e.rewritten(),
                e.conversation(), e.askerKey(), e.authorUserId(), e.lastAskedOn(), e.verdicts(), evals));
        utteranceDrawStore.saveLedger(universeId, ledger);
    }

    /** 질문 평가가 읽는 좋은 질문 예시(SQ-I35). */
    @Transactional
    public void saveExamples(Long universeId, List<String> examples) {
        scopeGuard.requireUniverse(universeId);
        if (examples != null && examples.size() > 30) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "예시는 30개까지입니다.");
        }
        utteranceDrawStore.saveExamples(universeId, examples == null ? List.of() : examples);
    }

    /** 편집 화면이 읽는 목록 — 내려 둔 문항도 함께 온다. */
    @Transactional(readOnly = true)
    public List<StarterQuestion> listAll(Long universeId) {
        return repository.findByUniverseIdOrderBySortOrderAscStarterQuestionIdAsc(universeId);
    }

    @Transactional
    public StarterQuestion add(Long universeId, String question) {
        // 세기 전에 Universe 행을 잠근다 — 상한 하나 아래에서 동시에 더한 두 사람이 모두 세기를 지나 상한을 넘기거나, 같은 문구를 둘
        // 다 넣는다. 범위 검사보다 먼저인 이유는 lockCandidates 와 같다.
        universeRepository.lockForStarterQuestionWrite(universeId);
        scopeGuard.requireUniverse(universeId);
        String body = normalize(question);
        if (repository.countByUniverseId(universeId) >= StarterQuestion.MAX_PER_UNIVERSE) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Starter Question 은 범위당 " + StarterQuestion.MAX_PER_UNIVERSE + "개까지입니다.");
        }
        List<StarterQuestion> existing = listAll(universeId);
        requireNoDuplicate(existing, body, null);
        int nextOrder = existing.isEmpty() ? 0 : existing.get(existing.size() - 1).getSortOrder() + 1;
        return repository.save(StarterQuestion.builder()
                .universeId(universeId)
                .question(body)
                .sortOrder(nextOrder)
                .build());
    }

    /** {@code universeId} 는 그 문항이 사는 Universe — 다르면 찾을 수 없다고 답한다. */
    @Transactional
    public StarterQuestion edit(Long universeId, Long starterQuestionId, String question) {
        // 더하기와 같은 락이다 — 잠그지 않으면 같은 문구로 동시에 더하고 고친(또는 둘이 고친) 두 쪽이 모두 검사를 지나 두 줄이 된다.
        // 문항을 읽기 전에 잠그는 이유는 add 와 같다: 앞선 읽기가 스냅숏을 고정하면 잠근 뒤에도 앞선 쪽의 문구를 못 본다.
        universeRepository.lockForStarterQuestionWrite(universeId);
        StarterQuestion target = requireOwned(starterQuestionId);
        if (!universeId.equals(target.getUniverseId())) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND,
                    "Starter Question 을 찾을 수 없습니다: " + starterQuestionId);
        }
        // gold 가 뒷받침하는 문구는 그 gold 의 발화다 — 여기서 고치면 둘로 갈린다. 문구는 gold 가 merge 로 바뀔 때 따라 바뀐다.
        // 되짚기가 실패하면 그대로 던진다: 쓰기는 모르면 막는다.
        if (!goldEvalCaseLookupService.byQuestion(target.getUniverseId(), List.of(target.getQuestion())).isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Gold 가 뒷받침하는 Starter Question 은 여기서 고치지 않습니다 — Eval 에서 그 Gold 질문을 고치면 "
                            + "merge 될 때 따라 바뀝니다.");
        }
        String body = normalize(question);
        requireNoDuplicate(listAll(target.getUniverseId()), body, starterQuestionId);
        target.edit(body);
        return repository.save(target);
    }

    /**
     * 같은 문구가 두 줄로 서면 화면이 고장 나 보인다 — 내려 둔 문항까지 함께 본다. 그러지 않으면
     * 잠시 내린 문항을 다시 만들게 되고, 다시 올리는 순간 두 줄이 된다.
     *
     * <p>더하는 자리와 고치는 자리가 <b>같은 검사</b>를 지나야 한다 — 한쪽만 막으면 더하기로는
     * 못 만드는 두 줄을 고치기로 만들 수 있다.
     *
     * @param self 고치는 문항 자신의 id — 자기 문구는 충돌이 아니다. 더할 때는 {@code null}
     */
    private static void requireNoDuplicate(List<StarterQuestion> existing, String body, Long self) {
        boolean clash = existing.stream()
                .filter(q -> self == null || !self.equals(q.getStarterQuestionId()))
                .anyMatch(q -> q.getQuestion().equals(body));
        if (clash) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이미 등록된 Starter Question 입니다.");
        }
    }

    @Transactional
    public StarterQuestion setActive(Long starterQuestionId, boolean active) {
        StarterQuestion target = requireOwned(starterQuestionId);
        target.setActive(active);
        return repository.save(target);
    }

    /** 위 이웃과 자리를 맞바꾼다. 맨 위면 아무 일도 일어나지 않는다. */
    @Transactional
    public void moveUp(Long starterQuestionId) {
        swapWithNeighbour(starterQuestionId, -1);
    }

    /** 아래 이웃과 자리를 맞바꾼다. 맨 아래면 아무 일도 일어나지 않는다. */
    @Transactional
    public void moveDown(Long starterQuestionId) {
        swapWithNeighbour(starterQuestionId, 1);
    }

    // 끝에서 더 밀면 목록 밖으로 나가는 대신 제자리에 선다 — 목록 편집에서 사람이 기대하는 답이다.
    private void swapWithNeighbour(Long starterQuestionId, int offset) {
        StarterQuestion target = requireOwned(starterQuestionId);
        List<StarterQuestion> ordered = listAll(target.getUniverseId());
        int index = indexOf(ordered, starterQuestionId);
        int neighbour = index + offset;
        if (index < 0 || neighbour < 0 || neighbour >= ordered.size()) {
            return;
        }
        // 저장된 값이 아니라 <b>지금 목록에서의 자리</b>로 다시 매긴다 — 옛 배포에서 sortOrder 가
        // 전부 0 일 수 있어, 두 행의 값만 맞바꾸면 순서가 그대로다.
        for (int i = 0; i < ordered.size(); i++) {
            ordered.get(i).moveTo(i);
        }
        ordered.get(index).moveTo(neighbour);
        ordered.get(neighbour).moveTo(index);
        repository.saveAll(ordered);
    }

    @Transactional
    public void delete(Long starterQuestionId) {
        repository.delete(requireOwned(starterQuestionId));
    }

    /**
     * gold 를 바꾼 merge 가 부른다 — 사람의 요청이 아니라 게이트를 지나지 않는다. merge 는 이미 커밋됐으므로 따로 커밋한다.
     *
     * @param before merge 전 main 의 caseKey → gold 발화
     * @param after  merge 뒤 main 의 caseKey → gold 발화
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public StarterQuestionGoldFollower.Plan applyGoldFollow(Long universeId, Map<String, String> before,
                                                            Map<String, String> after) {
        // 더하기·고치기와 같은 락 아래서 목록을 읽고 정한다 — 락 밖에서 읽은 목록으로 정하면, 그 사이 사람이 새 문구와 같은 문항을
        // 더했을 때 바꾸기로 정해져 한 문구가 두 줄이 된다. 락이 첫 조회인 이유는 add 와 같다.
        universeRepository.lockForStarterQuestionWrite(universeId);
        StarterQuestionGoldFollower.Plan plan = StarterQuestionGoldFollower.plan(before, after, listAll(universeId));
        for (Map.Entry<Long, String> e : plan.reworded().entrySet()) {
            repository.findById(e.getKey()).ifPresent(q -> {
                q.edit(e.getValue());
                repository.save(q);
            });
        }
        plan.deleted().forEach(id -> repository.findById(id).ifPresent(repository::delete));
        return plan;
    }

    /** 범위 해체가 부른다 — 게이트를 지나지 않는다(해체 표시가 선 범위는 게이트가 전원을 막는다). */
    @Transactional
    public void deleteByUniverse(Long universeId) {
        repository.deleteByUniverseId(universeId);
        textStoreService.deleteByEntity(TextStoreEntityType.STARTER_QUESTION_DRAW, String.valueOf(universeId));
    }

    private StarterQuestion requireOwned(Long starterQuestionId) {
        StarterQuestion target = repository.findById(starterQuestionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Starter Question 을 찾을 수 없습니다: " + starterQuestionId));
        scopeGuard.requireUniverse(target.getUniverseId());
        return target;
    }

    private static int indexOf(List<StarterQuestion> ordered, Long starterQuestionId) {
        for (int i = 0; i < ordered.size(); i++) {
            if (ordered.get(i).getStarterQuestionId().equals(starterQuestionId)) {
                return i;
            }
        }
        return -1;
    }

    private static String normalize(String question) {
        String body = question == null ? "" : question.trim();
        if (body.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Starter Question 은 비울 수 없습니다.");
        }
        if (body.length() > StarterQuestion.MAX_LENGTH) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Starter Question 은 " + StarterQuestion.MAX_LENGTH + "자까지입니다.");
        }
        return body;
    }
}
