package com.daquv.quvi.dto.starterquestion;

import com.daquv.quvi.service.starterquestion.UtteranceDrawStore;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 검토 화면이 읽는 것(SQ-C6). 대기 후보에는 질문한 사람이 실리지 않는다 — 검토자는 문장과 답변만 본다(SQ-I40).
 *
 * @param awaiting {@code awaiting}·{@code approved}·{@code rejected}·{@code users}·{@code filtered}·{@code stats} 가
 *                 {@code null} 이면 저장된 목록을 읽지 못한 것이다 — 빈 목록(없음)과 다르다. {@code users} 는 후보를,
 *                 {@code filtered} 는 문장 장부를, {@code stats} 는 둘 다 읽어야 한다
 * @param withheld 대기 중이지만 보는 사람의 역할에 낼 답변을 몰라 세우지 않은 후보의 id — {@code awaiting} 에 없다(SQ-I33).
 *                 {@code awaiting} 과 함께 {@code null} 이 된다
 * @param reportUnreadable {@code report} 가 없는 것(수확한 적 없음)이 아니라 읽지 못한 것
 * @param lastCompletedAt 시험 실행이 아닌 수확이 마지막으로 끝난 때 — {@code report} 는 가장 최근 수확(실패·시험 실행 포함)이라
 *                        그것이 덮은 뒤에도 이 값은 남는다. 끝난 수확이 없으면 {@code null}
 */
public record UtteranceReviewDto(Settings settings, StarterQuestionBoardDto.Report report, boolean reportUnreadable,
                                 LocalDateTime lastCompletedAt, List<Awaiting> awaiting, List<String> withheld,
                                 List<Decided> approved, List<Decided> rejected, List<UserRow> users,
                                 List<Filtered> filtered, List<PromptStat> stats) {

    /** {@code simple}·{@code compound}·{@code schedule}·{@code examples}·{@code excludedUsers} 가 {@code null} 이면 읽지 못한 것이다 — 비어 있는 것과 다르다. */
    public record Settings(Integer simple, Integer compound, int maxSlots, String operatorUserId, String operatorRefusal,
                           Schedule schedule, List<String> examples, int queueLimit, List<String> excludedUsers) {
    }

    public record Schedule(List<Window> windows, int intervalHours, int maxVerifications) {
    }

    public record Window(List<Integer> days, String from, String to) {
    }

    public record Turn(String role, String text) {
    }

    public record Table(String name, List<String> columns, Integer rowCount, List<List<String>> sample) {
    }

    /** @param sql 답변이 기댄 SELECT, 모르거나 보는 사람의 역할에 낼 수 없으면 null */
    public record Run(LocalDateTime at, long millis, String answer, List<Table> tables, String sql) {
    }

    /**
     * @param original 날짜를 바꿨으면 바꾸기 전 문장
     * @param askers   제외한 사용자를 뺀 수, 제외한 사용자를 읽지 못했으면 null
     */
    public record Awaiting(String id, String kind, String sentence, String original, boolean rewritten,
                           List<Turn> conversation, Integer askers, LocalDate lastAskedOn, Integer score, Run run) {
    }

    /**
     * @param askers       제외한 사용자를 뺀 수, 제외한 사용자를 읽지 못했으면 null
     * @param failedChecks 거절한 때 걸린 체크
     */
    public record Decided(String id, String kind, String sentence, String original, Integer askers, Integer score,
                          String by, LocalDateTime at, List<String> failedChecks, String comment) {
    }

    public record UserRow(String userId, int authored, int approved, int rejected, double meanScore, boolean excluded) {
    }

    /** 자동으로 걸러진 문장 하나와 그 판정(SQ-I42 · SQ-I43). 질문한 사람은 싣지 않는다. */
    public record Filtered(String id, String kind, String sentence, String original, int askers, String fate, Integer score,
                           String duplicateOf, LocalDateTime at, String promptVersion, String model,
                           List<Eval> evals) {
    }

    public record Eval(String by, LocalDateTime at, String verdict, String comment) {
    }

    /**
     * 프롬프트 버전별로 에이전트의 판정이 사람과 얼마나 맞았나 — 프롬프트를 고칠 때 보는 수치다(SQ-I43).
     *
     * @param right    사람이 "맞게 걸렀다" 한 자동 탈락
     * @param wrong    사람이 "잘못 걸렀다" 한 자동 탈락
     * @param approved 이 판정을 지나 사람이 승인한 후보
     * @param rejected 이 판정을 지나 사람이 거절한 후보
     */
    public record PromptStat(String promptVersion, String model, int right, int wrong, int approved, int rejected) {
    }

    public static Filtered filteredOf(UtteranceDrawStore.LedgerEntry e) {
        UtteranceDrawStore.Verdict v = e.last();
        UtteranceDrawStore.Judgement j = v == null ? null : v.judged();
        return new Filtered(e.id(), e.kind().name(), e.sentence() != null ? e.sentence() : e.raw(), e.original(),
                v == null ? 0 : v.askers(), v == null ? null : v.fate(), j == null ? null : j.score(),
                j == null ? null : j.duplicateOf(), v == null ? null : v.at(),
                j == null ? null : j.promptVersion(), j == null ? null : j.model(),
                e.evals() == null ? List.of() : e.evals().stream()
                        .map(x -> new Eval(x.by(), x.at(), x.verdict(), x.comment())).toList());
    }

    /**
     * @param excluded 제외한 사용자, 읽지 못했으면 null
     * @param operator 보는 사람이 운영자인가 — 확인 실행의 답변과 표본을 그 역할의 것으로 싣는다
     */
    public static Awaiting awaitingOf(UtteranceDrawStore.Candidate c, Set<String> excluded, boolean operator) {
        UtteranceDrawStore.Run r = c.run();
        return new Awaiting(c.id(), c.kind().name(), c.sentence(), c.original(), c.rewritten(),
                c.conversation() == null ? List.of() : c.conversation().stream()
                        .map(t -> new Turn(t.role(), t.text())).toList(),
                excluded == null ? null : c.askersWithout(excluded), c.lastAskedOn(), c.judgement() == null ? null : c.judgement().score(),
                r == null ? null : new Run(r.at(), r.millis(), r.answerFor(operator), r.tables() == null ? List.of()
                        : r.tables().stream().map(t -> new Table(t.name(), t.columns(), t.rowCount(),
                                t.sampleFor(operator))).toList(), r.sqlFor(operator)));
    }

    /** @param excluded 제외한 사용자, 읽지 못했으면 null */
    public static Decided decidedOf(UtteranceDrawStore.Candidate c, Set<String> excluded) {
        UtteranceDrawStore.Decision d = c.decisions() == null || c.decisions().isEmpty() ? null
                : c.decisions().get(c.decisions().size() - 1);
        List<String> failed = d == null || d.checks() == null ? List.of() : d.checks().entrySet().stream()
                .filter(e -> "fail".equals(e.getValue())).map(Map.Entry::getKey).toList();
        return new Decided(c.id(), c.kind().name(), c.sentence(), c.original(),
                excluded == null ? null : c.askersWithout(excluded),
                c.judgement() == null ? null : c.judgement().score(), d == null ? null : d.by(), d == null ? null : d.at(),
                failed, d == null ? null : d.comment());
    }

    public static Schedule scheduleOf(UtteranceDrawStore.Schedule s) {
        return new Schedule(s.windows().stream().map(w -> new Window(w.days().stream().sorted().toList(), w.from(), w.to()))
                .toList(), s.intervalHours(), s.maxVerifications());
    }
}
