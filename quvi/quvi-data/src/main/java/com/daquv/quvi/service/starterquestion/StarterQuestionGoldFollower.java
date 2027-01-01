package com.daquv.quvi.service.starterquestion;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.StarterQuestion;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.StarterQuestionRepository;
import com.daquv.quvi.service.sl.branch.MainVersionCommitted;
import com.daquv.quvi.service.eval.GoldEvalCaseLookupService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * gold 를 바꾼 merge 가 main 에 들어오면, 그 gold 가 뒷받침하던 Starter Question 이 따라간다 — 발화가 바뀌면 문구가 바뀌고,
 * gold 가 지워지면 문항도 지워진다. gold 가 더해진 것은 아무것도 만들지 않는다: 운영자는 일 때문에 gold 를 더하기도 하고,
 * 화면에 세우는 것은 사람이 가져올 때뿐이다.
 *
 * <p>참조를 저장하지 않으므로 merge 전후의 main 을 caseKey 로 견준다 — 은퇴한 main 의 data 는 남아 있다. revert 는
 * {@link MainVersionCommitted} 를 내지 않으므로 따라가지 않는다.
 *
 * <p>실패해도 삼킨다 — merge 는 이미 커밋됐고, 문항이 옛 문구로 남는 것은 뒷받침이 사라진 것으로 화면에 보인다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StarterQuestionGoldFollower {

    /**
     * @param reworded 문항 id → 새 문구
     * @param deleted  지울 문항 id
     */
    public record Plan(Map<Long, String> reworded, List<Long> deleted) {
        boolean isEmpty() {
            return reworded.isEmpty() && deleted.isEmpty();
        }
    }

    private final LayerVersionRepository versionRepository;
    private final GoldEvalCaseLookupService goldEvalCaseLookupService;
    private final StarterQuestionRepository starterQuestionRepository;
    private final StarterQuestionService starterQuestionService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onMainVersionCommitted(MainVersionCommitted event) {
        if (event.newMainVersionId() == null || event.previousMainVersionId() == null) return;
        try {
            Long universeId = versionRepository.findById(event.newMainVersionId())
                    .map(LayerVersion::getUniverseId).orElse(null);
            if (universeId == null) return;
            // 문항이 없으면 gold 를 읽지 않으려는 지름길일 뿐이다 — 할 일은 락 아래서 다시 읽은 목록으로 정한다.
            if (starterQuestionRepository.countByUniverseId(universeId) == 0) return;
            Plan plan = starterQuestionService.applyGoldFollow(universeId,
                    goldEvalCaseLookupService.questionsByCaseKey(event.previousMainVersionId()),
                    goldEvalCaseLookupService.questionsByCaseKey(event.newMainVersionId()));
            if (plan.isEmpty()) return;
            log.info("[StarterQuestion] gold merge 를 따라감 universe={} reworded={} deleted={}",
                    universeId, plan.reworded().size(), plan.deleted().size());
        } catch (Exception e) {
            log.warn("[StarterQuestion] gold merge 따라가기 실패 mainVersionId={} reason={}",
                    event.newMainVersionId(), e.getMessage(), e);
        }
    }

    /**
     * merge 전후 gold 발화(caseKey → 발화)로 문항마다 할 일을 정한다. 비교는 되짚기와 같은 규칙(앞뒤 공백만 걷는다)이다.
     * 문항을 뒷받침하던 케이스는 merge 전에 같은 발화였던 케이스들이다.
     *
     * <ul>
     *   <li>그 케이스 중 하나라도 발화가 그대로면 그대로 둔다.</li>
     *   <li>그 케이스의 발화가 바뀌었으면 새 문구로 바꾼다 — 다른 케이스가 옛 문구를 새로 가졌어도 따라간다.
     *       새 문구가 비었거나 문항 길이 한도를 넘으면 문항이 될 수 없으므로 지운다 — gold 를 지운 것과 같다.</li>
     *   <li>그 케이스가 모두 사라졌으면 지운다. 같은 문구의 gold 가 merge 뒤에도 있으면 여전히 뒷받침되므로 그대로 둔다.</li>
     *   <li>새 문구가 같은 merge 의 바꾸기를 모두 마친 목록의 다른 문항과 같으면(한 줄이 두 번 선다) 지운다.</li>
     * </ul>
     */
    static Plan plan(Map<String, String> before, Map<String, String> after, List<StarterQuestion> starters) {
        Set<String> afterWordings = new HashSet<>();
        after.values().forEach(q -> afterWordings.add(q.trim()));
        Map<String, List<String>> caseKeysByBeforeWording = new LinkedHashMap<>();
        before.forEach((key, q) -> caseKeysByBeforeWording.computeIfAbsent(q.trim(), w -> new ArrayList<>()).add(key));

        Set<String> taken = new HashSet<>();
        Map<Long, String> wanted = new LinkedHashMap<>();
        List<Long> deleted = new ArrayList<>();
        for (StarterQuestion s : starters) {
            String wording = s.getQuestion().trim();
            List<String> caseKeys = caseKeysByBeforeWording.get(wording);
            String next = caseKeys == null ? null : followedWording(wording, caseKeys, after);
            if (caseKeys == null || wording.equals(next)) {
                taken.add(wording);
            } else if (next == null) {
                if (afterWordings.contains(wording)) {
                    taken.add(wording);
                } else {
                    deleted.add(s.getStarterQuestionId());
                }
            } else if (next.isEmpty() || next.length() > StarterQuestion.MAX_LENGTH) {
                deleted.add(s.getStarterQuestionId());
            } else {
                wanted.put(s.getStarterQuestionId(), next);
            }
        }
        // 겹침은 모든 바꾸기를 정한 뒤의 목록과 본다 — 문항을 하나씩 그때의 목록과 견주면, 한 케이스가 다른 케이스의 옛 발화로
        // 바뀐 merge 에서 곧 바뀔 문항의 옛 문구와 겹쳐 지워지고, 결과가 목록 순서에 따라 달라진다.
        Map<Long, String> reworded = new LinkedHashMap<>();
        wanted.forEach((id, body) -> {
            if (taken.add(body)) {
                reworded.put(id, body);
            } else {
                deleted.add(id);
            }
        });
        return new Plan(reworded, deleted);
    }

    /** 뒷받침하던 케이스가 merge 뒤에 가진 발화 — 하나라도 그대로면 그 문구, 모두 사라졌으면 null. */
    private static String followedWording(String wording, List<String> caseKeys, Map<String, String> after) {
        String next = null;
        for (String key : caseKeys) {
            String q = after.get(key);
            if (q == null) {
                continue;
            }
            String body = q.trim();
            if (body.equals(wording)) {
                return wording;
            }
            if (next == null) {
                next = body;
            }
        }
        return next;
    }
}
