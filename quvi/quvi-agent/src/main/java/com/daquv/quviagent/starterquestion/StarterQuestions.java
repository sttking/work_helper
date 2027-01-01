package com.daquv.quviagent.starterquestion;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.daquv.quviagent.contract.StarterQuestionsApi;
import com.daquv.quviagent.identity.PersonKey;
import lombok.extern.slf4j.Slf4j;

/**
 * 빈 대화가 내보이는 첫 질문들 — 그 사람에게 보이는 앱이 보탠 것, 그 사람의 Universe 의 것(quvi-data 가 그 사람 권한으로 낼 때)을
 * 잇는다.
 *
 * <p>읽기는 실패하지 않는다: 목록은 화면의 장식이라, 한 출처를 못 읽으면 그 출처만 비고 나머지는 그대로 나간다. 뽑는 줄은 Universe 의
 * 것뿐이라 {@code redrawable} 은 그 출처가 말한 그대로다.
 */
@Slf4j
final class StarterQuestions {

    /** 그 사람에게 보이는 앱들이 보탠 문장, 앱 순서대로. */
    @FunctionalInterface
    interface AppReader {
        List<String> startersOf(PersonKey person);
    }

    /**
     * 그 사람의 Universe 가 빈 대화에 내는 문장(운영자가 고정한 것 뒤에 뽑힌 것). 계약: 던지지 않는다 — 못 읽거나 내는 길이 없으면
     * {@link Universe#NONE}.
     */
    @FunctionalInterface
    interface UniverseReader {
        Universe of(PersonKey person);
    }

    /** @param redrawable 다시 읽으면 뽑힌 줄이 달라질 수 있다 */
    record Universe(List<String> questions, boolean redrawable) {
        static final Universe NONE = new Universe(List.of(), false);
    }

    static final StarterQuestionsApi.StarterQuestionList EMPTY = new StarterQuestionsApi.StarterQuestionList(List.of(),
            false);

    private final AppReader apps;
    private final UniverseReader universe;

    StarterQuestions(AppReader apps, UniverseReader universe) {
        this.apps = apps;
        this.universe = universe;
    }

    // Universe 의 것이 맨 뒤다 — 그 안의 뽑힌 줄은 사람이 고른 줄을 밀어내지 않는다(SQ-I17), 그리고 읽을 때마다 바뀐다.
    StarterQuestionsApi.StarterQuestionList forPerson(PersonKey person) {
        Universe fromUniverse = fromUniverse(person);
        List<String> merged = merge(List.of(fromApps(person), fromUniverse.questions()));
        if (merged.isEmpty()) {
            return EMPTY;
        }
        return new StarterQuestionsApi.StarterQuestionList(
                merged.stream().map(StarterQuestionsApi.StarterQuestion::new).toList(), fromUniverse.redrawable());
    }

    /** 합치는 자리 — 앞 출처부터 차례로 잇고, 같은 문장은 먼저 나온 자리 하나만 남긴다(SQ-I6). */
    static List<String> merge(List<List<String>> sources) {
        Set<String> seen = new LinkedHashSet<>();
        for (List<String> source : sources) {
            seen.addAll(source);
        }
        return List.copyOf(seen);
    }

    private Universe fromUniverse(PersonKey person) {
        try {
            Universe read = universe.of(person);
            return read == null ? Universe.NONE : read;
        } catch (RuntimeException e) {
            log.warn("[StarterQuestion] Universe 의 문장을 못 읽어 그 출처는 비운다: {}", e.toString());
            return Universe.NONE;
        }
    }

    private List<String> fromApps(PersonKey person) {
        try {
            return apps.startersOf(person);
        } catch (RuntimeException e) {
            log.warn("[StarterQuestion] 앱의 문장을 못 읽어 그 출처는 비운다: {}", e.toString());
            return List.of();
        }
    }
}
