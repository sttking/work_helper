package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.eval.OutcomeType;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * gold 케이스를 <b>발화로</b> 읽는 자리 — 되짚기(이 문항에 gold 가 있나)와 고르기(어떤 gold 가 있나)
 * 둘 다 여기를 지난다. 어느 쪽도 참조를 저장하지 않는다.
 *
 * <p>되짚기가 성립하는 근거는 등록 게이트다: gold 등록이 {@code (universeId, inputQuestion)} 중복을
 * 거부하므로 한 범위 안에서 발화가 곧 키다. 그래서 여기 판정은 <b>등록 게이트와 같은 규칙</b>이어야
 * 한다 — {@link EvalCrudService#canonicalQuestion} 의 규칙(앞뒤 공백만 걷는다)을 그대로 쓴다.
 * 한쪽만 다르면 "gold 있음"이라 보여 준 질문이 등록에서는 새 케이스가 된다.
 *
 * <p>함정: {@code inputQuestion} 은 컬럼이 아니라 text_store 다. 케이스마다 읽으면 N+1 이므로
 * 배치로 한 번에 읽는다.
 */
@Service
@RequiredArgsConstructor
public class GoldEvalCaseLookupService {

    /**
     * gold 케이스 한 건의 표시용 단면.
     *
     * @param lastRunPassed 가장 최근 실행의 판정. {@code null} 은 <b>실패가 아니라 판정이 없다</b>는
     *                      값이다 — 한 번도 안 돌았거나 마지막 실행이 아직 판정 전이다
     */
    public record GoldCase(Integer evalCaseId, Integer displayNo, String question,
                           Boolean lastRunPassed) {
    }

    private final EvalCaseRepository evalCaseRepository;
    private final EvalRunService evalRunService;
    private final TextStoreService textStoreService;
    private final EvalCaseVersionService evalCaseVersionService;

    /**
     * 준 발화 중 이 범위에 gold 케이스가 있는 것만 담아 돌려준다 — 없는 발화는 키 자체가 빠진다.
     *
     * <p>같은 발화의 케이스가 둘 이상인 옛 배포에서는 먼저 등록된 것(id 가 작은 쪽)을 고른다.
     * 중복 거부 게이트가 생기기 전 행이라 어느 쪽도 "그 질문의 정답"이지만, 화면이 조회마다 다른
     * 번호를 보이면 운영자가 무엇을 고쳐야 할지 모른다.
     */
    @Transactional(readOnly = true)
    public Map<String, GoldCase> byQuestion(Long universeId, Collection<String> questions) {
        if (universeId == null || questions == null || questions.isEmpty()) {
            return Map.of();
        }
        // 앞뒤 공백만 걷고 비교한다 — Starter Question 은 저장할 때 본문을 다듬으므로, 옛 gold 행이
        // 다듬기 전 표기로 남아 있으면 같은 문장이 "뒷받침 없음" 으로 보인다. 되짚기와 gold 등록의
        // 중복 거부가 같은 규칙이어야 한다(EvalCrudService.canonicalQuestion).
        Map<String, String> wanted = new LinkedHashMap<>();
        for (String question : questions) {
            if (question != null) {
                wanted.putIfAbsent(question.trim(), question);
            }
        }

        Map<String, GoldCase> matched = new LinkedHashMap<>();
        for (GoldCase candidate : allOf(universeId)) {
            String asked = candidate.question() == null ? null : wanted.get(candidate.question().trim());
            if (asked != null) {
                matched.putIfAbsent(asked, candidate);
            }
        }
        return matched;
    }

    /**
     * 한 쪽 분량의 gold 케이스. 고르는 화면이 쓴다.
     *
     * <p>정렬은 <b>번호 오름차순</b>이다. 화면이 "몇 번째–몇 번째 / 몇 건" 으로 자리를 말하는데
     * 목록이 역순이면 그 두 수가 서로 다른 것을 가리켜, 1–20 이라 적힌 쪽에 158..139 가 선다.
     * 번호가 곧 등록 순(append-only)이라 이 정렬이 그 두 수를 같은 것으로 만든다.
     *
     * <p>계약: 잘린 만큼은 {@code total} 로 말한다 — 조용히 자르면 그 목록이 전부인 줄 알고 이미
     * 있는 gold 를 다시 만든다.
     *
     * @param offset 0 이상. 전체 수를 넘으면 빈 쪽이 온다(오류가 아니다 — 그 사이 케이스가 줄면
     *               화면이 들고 있던 자리가 끝을 넘는다)
     */
    @Transactional(readOnly = true)
    public GoldPage pageOf(Long universeId, int offset, int limit) {
        if (universeId == null || limit <= 0) {
            return new GoldPage(List.of(), 0);
        }
        List<GoldCase> all = new ArrayList<>(allOf(universeId));
        // 번호가 없는 옛 행은 뒤로 보낸다 — 섞이면 그 자리부터 번호와 자리가 어긋난다.
        all.sort(Comparator.comparing(GoldCase::displayNo,
                        Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(GoldCase::evalCaseId));
        int from = Math.min(Math.max(offset, 0), all.size());
        return new GoldPage(List.copyOf(all.subList(from, Math.min(from + limit, all.size()))),
                all.size());
    }

    /**
     * @param total <b>고를 수 있는</b> 케이스 수. 발화가 없어 목록에서 빠지는 행은 세지 않는다 —
     *              세면 넘길 쪽이 남은 것처럼 보이다가 빈 쪽에 닿는다
     */
    public record GoldPage(List<GoldCase> cases, int total) {
    }

    /**
     * 빈 채팅 화면이 고정 문항 아래에 뽑아 세우는 후보 — turn 0 이 SQL 을 기대하고, 가장 최근 실행에서 통과했고, 운영자가
     * 뽑기에서 빼지 않은 gold 케이스. 등록 순.
     *
     * <p>판정 없음({@code null})은 빠진다 — 통과한 적이 확인된 질문만 사람 앞에 선다.
     */
    @Transactional(readOnly = true)
    public List<GoldCase> drawCandidates(Long universeId) {
        if (universeId == null) {
            return List.of();
        }
        return allOf(universeId, test -> !EvalCrudService.starterDrawOff(test) && turn0ExpectsSql(test)).stream()
                .filter(c -> Boolean.TRUE.equals(c.lastRunPassed()))
                .toList();
    }

    // 되물음을 기대하는 케이스는 Gold SQL 이 없다 — 그 통과는 답이 아니라 되물음이 돌아온다는 증거라, 뽑히면 모호한 문장이
    // 첫 질문으로 선다. 읽히지 않는 값은 EvalCrudService.parseOutcomeType 처럼 미선언(SQL 기대)으로 읽되, 채팅 화면이
    // 읽을 때마다 도는 자리라 경고 log 는 남기지 않는다.
    private static boolean turn0ExpectsSql(EvalCase test) {
        OutcomeType declared = OutcomeType.storedDeclaration(OutcomeType.parse(test.getTurn0OutcomeType()));
        return OutcomeType.effective(declared) == OutcomeType.PRODUCES_SQL;
    }

    /**
     * 한 Version 의 gold 케이스 발화를 {@code caseKey} 로 — Version 마다 사본이라 id 는 갈리고 caseKey 가 같은 케이스를 잇는다.
     * 발화나 caseKey 가 없는 케이스는 빠진다.
     */
    @Transactional(readOnly = true)
    public Map<String, String> questionsByCaseKey(Long versionId) {
        if (versionId == null) {
            return Map.of();
        }
        List<EvalCase> tests = evalCaseRepository.findByVersionIdOrderByIdAsc(versionId);
        if (tests.isEmpty()) {
            return Map.of();
        }
        Map<String, String> questionByEvalCaseId = textStoreService.readBatch(
                TextStoreEntityType.EVAL_CASE,
                tests.stream().map(t -> String.valueOf(t.getId())).toList(),
                "inputQuestion");
        Map<String, String> byCaseKey = new LinkedHashMap<>();
        for (EvalCase test : tests) {
            String question = questionByEvalCaseId.get(String.valueOf(test.getId()));
            if (question != null && test.getCaseKey() != null) {
                byCaseKey.putIfAbsent(test.getCaseKey(), question);
            }
        }
        return byCaseKey;
    }

    /**
     * 등록 순(id 오름차순). 발화가 없는 케이스는 빠진다 — 고를 수도 되짚을 수도 없다.
     *
     * <p>뒷받침하는 gold 는 active main 의 것이다 — Starter Question 은 운영 중인 자리라, Branch 에만 있는 gold 는
     * 아직 승인되지 않은 기준이다.
     */
    private List<GoldCase> allOf(Long universeId) {
        return allOf(universeId, test -> true);
    }

    private List<GoldCase> allOf(Long universeId, Predicate<EvalCase> keep) {
        Long mainVersionId = evalCaseVersionService.readVersion(null, universeId);
        if (mainVersionId == null) {
            return List.of();
        }
        List<EvalCase> tests = evalCaseRepository.findByVersionIdOrderByIdAsc(mainVersionId).stream()
                .filter(keep)
                .toList();
        if (tests.isEmpty()) {
            return List.of();
        }
        Map<String, String> questionByEvalCaseId = textStoreService.readBatch(
                TextStoreEntityType.EVAL_CASE,
                tests.stream().map(t -> String.valueOf(t.getId())).toList(),
                "inputQuestion");
        Map<Integer, Boolean> lastVerdict = evalRunService.latestOverallPassedByCase(universeId, mainVersionId);

        List<GoldCase> cases = new ArrayList<>();
        for (EvalCase test : tests) {
            String question = questionByEvalCaseId.get(String.valueOf(test.getId()));
            if (question != null) {
                cases.add(new GoldCase(test.getId(), test.getDisplayNo(), question,
                        lastVerdict.get(test.getId())));
            }
        }
        return cases;
    }
}
