package com.daquv.quviagent.llmsetting;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.group.EarlierModelLists;
import com.daquv.quviagent.settings.DeploymentMarks;
import com.daquv.quviagent.settings.EarlierSettingStep;

import lombok.extern.slf4j.Slf4j;

/**
 * 옛 quvi 의 모델 선택 제한(Universe 가 사람에게 연 모델 목록)을 Group 의 {@code MODEL_ALLOWED} 로 옮긴다(LLM-I27) — 옛 목록이 좁히던
 * 모델이 등록 때문에 모두에게 열리지 않게. 옛 quvi 에서 한 사람이 고를 수 있던 모델은 그 Universe 의 모델(없으면 배포의 기본)과 그 Universe
 * 전원에게 열린 줄과 그 사람을 적은 줄이다.
 *
 * <p>불변식: 등록한 모델 전부를 고를 수 있던 사람에게는 목록을 두지 않는다. 고를 수 있던 모델이 하나도 등록되지 않은 사람은 배포의 기본 모델
 * 하나만 고른다 — 목록이 없으면 모두 열린다. 한 Universe 의 모든 사람이 같은 목록이면 그 Universe 의 Group 에
 * 두고, 줄이 사람마다 달랐으면 같은 목록을 가진 사람들마다 Group 하나를 만든다 — Group 목록은 교집합이라(PID-I31) 한 사람이 서로 다른 목록
 * Group 둘에 들면 둘 다 못 쓰는 모델이 생기기 때문이다. 사람이 그 Universe 의 Group 에 이미 목록을 정했으면 건드리지 않는다.
 */
@Slf4j
@Component
@Order(20)
class ModelListsImport implements EarlierSettingStep {

    private final QuviLlmSettings old;
    private final LlmRegistry registry;
    private final EarlierModelLists groups;
    private final DeploymentMarks marks;

    ModelListsImport(QuviLlmSettings old, LlmRegistry registry, EarlierModelLists groups, DeploymentMarks marks) {
        this.old = old;
        this.registry = registry;
        this.groups = groups;
        this.marks = marks;
    }

    @Override
    public String key() {
        return "modelLists";
    }

    @Override
    public boolean run() {
        // 키 파일을 읽지 못해 LLM 걸음이 표시 없이 끝나도 모델은 이미 모두에게 열려 있다 — 모델 등록만 끝났으면 옮긴다.
        if (!marks.has(EarlierSettingStep.markOf("llm")) && !marks.has(LlmImport.MODELS_MARK)) {
            log.info("[llm-import] the model lists wait for the LLM models to be registered");
            return false;
        }
        // current() 는 읽지 못한 등록을 빈 것으로 답한다 — 그것으로 계산하면 좁힐 것이 없다고 표시가 선다.
        LlmRegistry.Snapshot snapshot = registry.readOrThrow();
        if (snapshot.providers().stream().anyMatch(p -> !LlmImport.ACTOR.equals(p.updatedBy()))) {
            log.info("[llm-import] LLM models are registered by a person; the earlier model lists are left out");
            return true;
        }
        QuviLlmSettings.Source source = old.read();
        LlmImport.Plan plan = LlmImport.Plan.of(source);
        Map<LlmImport.ModelKey, String> ids = LlmImport.idsOf(snapshot);
        Set<String> every = new HashSet<>(ids.values());
        String defaultId = snapshot.defaultModel().map(RegisteredModel::id).orElse(null);

        Map<Long, List<QuviLlmSettings.Person>> people = new LinkedHashMap<>();
        source.bases().forEach(b -> people.computeIfAbsent(b.universeId(), k -> new ArrayList<>()));
        for (QuviLlmSettings.Person person : source.people()) {
            if (person.universeId() != null) {
                people.computeIfAbsent(person.universeId(), k -> new ArrayList<>()).add(person);
            }
        }
        int restrictedUniverses = 0;
        int groupsMade = 0;
        int left = 0;
        int waiting = 0;
        for (Map.Entry<Long, List<QuviLlmSettings.Person>> universe : people.entrySet()) {
            List<EarlierModelLists.Restricted> lists = listsOf(universe.getKey(), universe.getValue(), plan, ids,
                    every, defaultId);
            boolean whole = lists.size() == 1 && lists.get(0).people().size() == universe.getValue().size();
            EarlierModelLists.Outcome outcome = groups.apply(universe.getKey(), lists, whole);
            switch (outcome.result()) {
                case DONE -> {
                    if (outcome.groupsMade() > 0) {
                        restrictedUniverses++;
                        groupsMade += outcome.groupsMade();
                    }
                }
                case LEFT -> left++;
                case NOT_READY -> waiting++;
            }
        }
        log.info("[llm-import] model lists: {} Universe(s) narrowed with {} Group list(s); {} Universe(s) left as a"
                + " person set them; {} not ready", restrictedUniverses, groupsMade, left, waiting);
        return waiting == 0;
    }

    // 사람마다 고를 수 있던 모델을 등록한 모델의 id 로 — 같은 목록을 가진 사람끼리 모은다. 등록한 모델 전부면 목록이 없다.
    private static List<EarlierModelLists.Restricted> listsOf(Long universeId, List<QuviLlmSettings.Person> people,
                                                              LlmImport.Plan plan,
                                                              Map<LlmImport.ModelKey, String> ids, Set<String> every,
                                                              String defaultId) {
        Map<Set<String>, TreeSet<String>> byList = new HashMap<>();
        for (QuviLlmSettings.Person person : people) {
            Set<String> open = new TreeSet<>();
            for (LlmImport.ModelKey model : plan.modelsOf(universeId, person.userId())) {
                String id = ids.get(model);
                if (id != null) {
                    open.add(id);
                }
            }
            // 옛 모델이 모두 등록에서 거절됐다 — 모델을 정하지 않은 Universe 처럼 배포의 기본만 연다.
            if (open.isEmpty() && defaultId != null) {
                open.add(defaultId);
            }
            if (open.equals(every)) {
                continue;
            }
            byList.computeIfAbsent(open, k -> new TreeSet<>()).add(person.userId());
        }
        List<EarlierModelLists.Restricted> out = new ArrayList<>();
        byList.entrySet().stream().sorted(Map.Entry.comparingByValue((a, b) -> a.first().compareTo(b.first())))
                .forEach(e -> out.add(new EarlierModelLists.Restricted(e.getValue(), e.getKey())));
        return out;
    }
}
