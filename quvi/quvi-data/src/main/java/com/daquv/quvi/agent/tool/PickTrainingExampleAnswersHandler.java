package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardSpeech;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.dto.PickTrainingExampleAnswersArgs;
import com.daquv.quvi.dto.decision.DecisionExampleDto;
import com.daquv.quvi.entity.DecisionExampleSource;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.decision.DecisionNodeSpec;
import com.daquv.quvi.service.decision.DecisionTrainingSetService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * EditTraining op pickAnswers — 사람이 예제마다 답을 고르는 확인 카드. 첫 호출은 아무것도 쓰지 않고, 카드를 누른 사람이 고른 답만
 * 그 사람으로 쓴다(DN-I3·MSF-C16). 참고 판정을 가리는 예제에는 agent 의 제안도 받지 않는다 — 제안이 사람의 고름을 끄는 것은
 * 참고 판정과 같다. 후보를 한 prompt 로 판정하는 node 는 예제가 아니라 turn 하나를 받아 그 후보 모두에 한꺼번에 답한다.
 */
public class PickTrainingExampleAnswersHandler
        extends AbstractToolHandler<ToolState, PickTrainingExampleAnswersArgs> {

    static final int MAX_ITEMS = 20;

    private final DecisionTrainingSetService trainingSet;
    private final SettingService settingService;

    public PickTrainingExampleAnswersHandler(DecisionTrainingSetService trainingSet, SettingService settingService) {
        super(PickTrainingExampleAnswersArgs.class);
        this.trainingSet = trainingSet;
        this.settingService = settingService;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.EDIT_TRAINING.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, PickTrainingExampleAnswersArgs args) {
        List<PickTrainingExampleAnswersArgs.Item> items = args.items() == null ? List.of() : args.items();
        DecisionNodeSpec spec = DecisionToolArgs.node(args.node());
        boolean byTurn = spec.packed();
        if (!byTurn && args.turn() != null && !args.turn().isBlank()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "turn is only for a node whose candidates are "
                    + "answered together; " + spec.nodeType() + " answers its examples one by one — pass items");
        }
        if (byTurn && (args.turn() == null || args.turn().isBlank())) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "turn is required on " + spec.nodeType()
                    + " — every candidate of one turn is answered at once: the sourceWorkflowId of its examples from "
                    + "ReadTraining view examples");
        }
        if (!byTurn && items.isEmpty()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "items is required — ids from ReadTraining view examples");
        }
        // 한 turn 의 카드는 그 turn 의 후보 수만큼 행을 싣고 돌아온다 — 상한은 따로 고르는 예제에만 건다
        if (!byTurn && items.size() > MAX_ITEMS) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "items holds at most " + MAX_ITEMS
                    + " examples per card — raise another card for the rest");
        }
        if (!state.hasScreenForCards()) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "A Training Example's answer is picked by a "
                    + "person pressing a card in the console conversation screen, so it cannot be picked here.");
        }
        Long universeId = UniverseScope.universeIdOf(state, settingService);
        if (universeId == null) {
            return UniverseScope.notConfigured(state);
        }
        Long versionId = state.getVersionId();
        boolean apply = state.confirms(args.confirm());
        if (byTurn) {
            return pickTurn(state, toolName, args, spec, universeId, versionId, items, apply);
        }
        Set<Long> seen = new HashSet<>();
        List<ConfirmRequiredData.PickRow> rows = new ArrayList<>();
        Map<Long, String> answers = new LinkedHashMap<>();
        for (PickTrainingExampleAnswersArgs.Item item : items) {
            if (item.id() == null || !seen.add(item.id())) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Every item needs a distinct id");
            }
            // 답을 고르는 사람이 Training Run 이 그 예제 앞에 붙이는 앞 교환을 함께 보게 단건 보기로 읽는다
            DecisionExampleDto e = trainingSet.view(universeId, versionId, item.id());
            if (!spec.nodeType().name().equals(e.nodeType())) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                        "Training Example " + item.id() + " belongs to " + e.nodeType() + ", not " + spec.nodeType());
            }
            String answer = DecisionToolArgs.answer(spec, item.answer());
            if (!apply && answer != null && hidesReference(spec, e)) {
                return hiddenReference(item.id());
            }
            if (answer != null) {
                answers.put(item.id(), answer);
            }
            rows.add(row(spec, e, answer));
        }
        if (!apply) {
            CardSpeech speech = CardSpeech.of(Said.of("lead.training.pickAnswers"),
                    Said.of("effect.training.pickAnswers"));
            return ToolResponse.success(ConfirmRequiredData.forDecision(
                    rows.stream().map(r -> "#" + r.id()).toList(), null,
                    new ConfirmRequiredData.PickPreview(spec.nodeType().name(), spec.meanings(), rows, null),
                    speech, state, toolName, args));
        }
        answers.forEach((id, answer) -> trainingSet.update(universeId, versionId, id, JsonMappers.DEFAULT
                .createObjectNode().put("answer", DecisionTrainingSetService.NO_ANSWER.equals(answer) ? null : answer)));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", "Answers written on this Branch.");
        data.put("answered", answers);
        data.put("usedAnswered", trainingSet.usedAnswered(universeId, versionId, spec.nodeType()));
        return ToolResponse.success(data);
    }

    // 후보를 한 prompt 로 판정하는 node — 한 turn 의 후보 모두를 카드에 싣고, 누르면 모두에 답한다. Training Run 은 한 turn 의 답 있는
    // 후보를 한 prompt 로 그리므로, 고른 몇 개만 답하면 운영이 묻지 않는 잘린 목록으로 배운다. 첫 선택지로 둔 후보 밖은 모두 둘째다.
    private String pickTurn(ToolState state, String toolName, PickTrainingExampleAnswersArgs args,
                            DecisionNodeSpec spec, Long universeId, Long versionId,
                            List<PickTrainingExampleAnswersArgs.Item> items, boolean apply) {
        String turn = args.turn().strip();
        List<DecisionExampleDto> candidates = trainingSet.turn(universeId, versionId, spec.nodeType(), turn);
        if (candidates.isEmpty()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "No Training Example of " + spec.nodeType()
                    + " on this Version comes from " + turn + " — pass the sourceWorkflowId ReadTraining view examples shows");
        }
        // 입력을 열지 못한 후보는 Training Run 이 빼고 그리므로, 그 turn 에 답하면 후보 하나가 빠진 목록으로 배운다
        List<Long> unreadable = candidates.stream().filter(e -> e.input() == null).map(DecisionExampleDto::id).toList();
        if (!unreadable.isEmpty()) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "The decision input of Training Examples "
                    + unreadable + " of " + turn + " cannot be opened (for example, the at-rest key changed), so the "
                    + "turn cannot be answered whole and no card is raised — set its candidates EXCLUDED or REMOVED "
                    + "with editExamples instead");
        }
        Map<Long, DecisionExampleDto> byId = new LinkedHashMap<>();
        candidates.forEach(e -> byId.put(e.id(), e));
        String first = spec.meanings().get(0);
        Map<Long, String> answers = new LinkedHashMap<>();
        for (PickTrainingExampleAnswersArgs.Item item : items) {
            if (item.id() == null || answers.containsKey(item.id())) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Every item needs a distinct id");
            }
            DecisionExampleDto e = byId.get(item.id());
            if (e == null) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Training Example " + item.id()
                        + " is not a candidate of " + turn + " on this Version");
            }
            String answer = DecisionToolArgs.answer(spec, item.answer());
            if (DecisionTrainingSetService.NO_ANSWER.equals(answer)) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "A candidate of a turn is not cleared alone "
                        + "— every candidate of " + turn + " gets " + spec.meanings() + ", the ones not set to " + first
                        + " the second");
            }
            if (!apply && answer != null && hidesReference(spec, e)) {
                return hiddenReference(item.id());
            }
            if (answer != null) {
                answers.put(item.id(), answer);
            }
        }
        if (!apply) {
            List<ConfirmRequiredData.PickRow> rows = candidates.stream().map(e -> row(spec, e, answers.get(e.id())))
                    .toList();
            CardSpeech speech = CardSpeech.of(Said.of("lead.training.pickTurn", "n", rows.size(), "turn", turn),
                    Said.of("effect.training.pickTurn", "first", first, "second", spec.meanings().get(1)));
            return ToolResponse.success(ConfirmRequiredData.forDecision(List.of(turn), null,
                    new ConfirmRequiredData.PickPreview(spec.nodeType().name(), spec.meanings(), rows, turn),
                    speech, state, toolName, args));
        }
        Set<Long> firstChoice = new HashSet<>();
        answers.forEach((id, answer) -> {
            if (first.equals(answer)) {
                firstChoice.add(id);
            }
        });
        int answered = trainingSet.answerTurn(universeId, versionId, spec.nodeType(), turn, firstChoice);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", "Every candidate of " + turn + " answered on this Branch.");
        data.put("turn", turn);
        data.put("answered", answered);
        data.put("answers", Map.of(first, firstChoice.size(), spec.meanings().get(1), answered - firstChoice.size()));
        data.put("usedAnswered", trainingSet.usedAnswered(universeId, versionId, spec.nodeType()));
        return ToolResponse.success(data);
    }

    private static String hiddenReference(Long id) {
        return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "Training Example " + id
                + " hides its reference until a person answers it, so no answer may be proposed for it — omit "
                + "answer and the operator picks on the card unprompted.");
    }

    private static ConfirmRequiredData.PickRow row(DecisionNodeSpec spec, DecisionExampleDto e, String proposed) {
        return new ConfirmRequiredData.PickRow(e.id(), itemName(spec, e), e.source(), e.answer(), e.reference(),
                proposed, e.input(), e.earlierExchanges());
    }

    // 답을 고르기 전 참고를 가리는 예제 — 서비스의 판정(DecisionTrainingSetService#referenceHidden)과 같은 조건이다.
    private static boolean hidesReference(DecisionNodeSpec spec, DecisionExampleDto e) {
        return e.answer() == null && (DecisionExampleSource.SAMPLE.name().equals(e.source())
                || !spec.showsReferenceBeforeAnswer());
    }

    private static String itemName(DecisionNodeSpec spec, DecisionExampleDto e) {
        try {
            return e.input() instanceof ObjectNode o ? spec.itemName(o) : null;
        } catch (RuntimeException ex) {
            return null;
        }
    }
}
