package com.daquv.quvi.service.starterquestion;

import com.daquv.quvi.service.SettingService;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.starterquestion.StarterQuestionChatDto;
import com.daquv.quvi.entity.StarterQuestion;
import com.daquv.quvi.service.eval.GoldEvalCaseLookupService;
import com.daquv.quvi.service.eval.GoldEvalCaseLookupService.GoldCase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

/**
 * 빈 채팅 화면이 읽는 목록의 조립 — 운영자가 고정한 문항 아래에, 마지막 Eval 를 통과한 gold 와 수확한 발화를 정해 둔 칸
 * 수만큼 <b>읽을 때마다 새로</b> 뽑아 세운다.
 *
 * <p>뽑기 쪽 실패는 삼킨다: 뽑기는 장식의 장식이라, 못 읽으면 그 칸 없이 선다(SQ-I3).
 *
 * <p>함정: <b>여기에 트랜잭션을 걸지 말 것.</b> 그 실패를 여기서 삼키는데, 한 트랜잭션을 공유하면 안쪽 호출의
 * 예외가 그 트랜잭션을 rollback-only 로 표시해 정상 응답이 커밋에서 터진다
 * ({@link StarterQuestionAuthoringViewService} 와 같은 이유).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StarterQuestionChatViewService {

    private final StarterQuestionService starterQuestionService;
    private final SettingService settingService;
    private final GoldEvalCaseLookupService goldEvalCaseLookupService;
    private final UtteranceDrawStore utteranceDrawStore;

    public StarterQuestionChatDto forCaller() {
        List<String> shown;
        try {
            shown = starterQuestionService.listForCaller().stream()
                    .map(StarterQuestion::getQuestion)
                    .toList();
        } catch (Exception e) {
            // 보여 줄 목록을 못 읽으면 빈 목록이다(오류가 아니다) — 다시 뽑기도 없다. 화면이 실패를 삼키는 것에 기대지 않는다.
            log.warn("[StarterQuestion] 보여 줄 문항을 못 읽어 빈 목록으로 낸다: {}", e.toString());
            return of(List.of(), List.of(), false);
        }
        Long universeId = settingService.universeIdOf(AuthContext.getCurrentUserId());
        if (universeId == null) {
            return of(shown, List.of(), false);
        }

        // 내려 둔 문항도 뺀다 — 운영자가 내린 문장이 뽑기로 되살아나면 내린 일이 무효가 된다.
        Set<String> taken;
        try {
            taken = starterQuestionService.listAll(universeId).stream()
                    .map(q -> q.getQuestion().trim())
                    .collect(Collectors.toCollection(HashSet::new));
        } catch (Exception e) {
            log.warn("[StarterQuestion] 문항을 못 읽어 뽑지 않는다: universeId={}", universeId, e);
            return of(shown, List.of(), false);
        }
        List<String> drawn = new ArrayList<>();
        boolean redrawable = false;

        try {
            int slots = starterQuestionService.goldDrawOf(universeId);
            if (slots > 0) {
                List<String> pool = goldEvalCaseLookupService.drawCandidates(universeId).stream()
                        .map(GoldCase::question)
                        .filter(Objects::nonNull)
                        .map(String::trim)
                        .filter(q -> !q.isEmpty() && !taken.contains(q))
                        .distinct()
                        .collect(Collectors.toCollection(ArrayList::new));
                redrawable |= drawInto(drawn, taken, pool, slots);
            }
        } catch (Exception e) {
            log.warn("[StarterQuestion] gold 뽑기 실패 — 그 칸 없이 내보낸다: universeId={}", universeId, e);
        }

        // 발화 뽑기 — 사람이 승인한 후보만(SQ-I32). 단순 다음 복합. 복합은 답이 가장 오래 걸려 맨 뒤에 선다(SQ-I20).
        try {
            UtteranceDrawStore.Slots slots = utteranceDrawStore.slotsOf(universeId);
            if (slots.any()) {
                redrawable |= drawInto(drawn, taken, new ArrayList<>(utteranceDrawStore.approvedSentences(universeId,
                        UtteranceDrawStore.Kind.SIMPLE)), slots.simple());
                redrawable |= drawInto(drawn, taken, new ArrayList<>(utteranceDrawStore.approvedSentences(universeId,
                        UtteranceDrawStore.Kind.COMPOUND)), slots.compound());
            }
        } catch (Exception e) {
            log.warn("[StarterQuestion] 발화 뽑기 실패 — 그 칸 없이 내보낸다: universeId={}", universeId, e);
        }
        return of(shown, drawn, redrawable);
    }

    /** 섞어서 칸만큼 뽑아 {@code drawn} 에 잇고 {@code taken} 에 더한다. @return 후보가 칸보다 많았는지 — 다시 뽑으면 달라질 수 있다 */
    private static boolean drawInto(List<String> drawn, Set<String> taken, List<String> pool, int slots) {
        if (slots <= 0) {
            return false;
        }
        pool.removeIf(q -> q == null || q.isBlank() || taken.contains(q.trim()));
        Collections.shuffle(pool, ThreadLocalRandom.current());
        for (String q : pool.subList(0, Math.min(slots, pool.size()))) {
            drawn.add(q);
            taken.add(q.trim());
        }
        return pool.size() > slots;
    }

    private static StarterQuestionChatDto of(List<String> shown, List<String> drawn, boolean redrawable) {
        List<StarterQuestionChatDto.Item> items = new ArrayList<>(shown.size() + drawn.size());
        shown.forEach(q -> items.add(new StarterQuestionChatDto.Item(q)));
        drawn.forEach(q -> items.add(new StarterQuestionChatDto.Item(q)));
        return new StarterQuestionChatDto(List.copyOf(items), redrawable);
    }
}
