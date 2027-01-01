package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.starterquestion.StarterQuestionBoardDto;
import com.daquv.quvi.entity.StarterQuestion;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.starterquestion.StarterQuestionAuthoringViewService;
import com.daquv.quvi.service.starterquestion.StarterQuestionService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Universe 의 Starter Question 목록 — 저작 화면의 더하기·고치기·옮기기·내리기·올리기·삭제. */
@Component
@RequiredArgsConstructor
public class StarterQuestionsSettingArea implements SettingArea {

    private static final Set<QuviRole> EDITORS = Collections.unmodifiableSet(EnumSet.of(QuviRole.SL_EDITOR));

    private final StarterQuestionService service;
    private final StarterQuestionAuthoringViewService viewService;
    private final UniverseScopeGuard scopeGuard;

    @Override
    public String name() {
        return "starterQuestions";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.STARTER_QUESTIONS;
    }

    @Override
    public String summary() {
        return "The Universe's Starter Questions on the empty conversation screen: add, reword, reorder, take down, "
                + "put up, delete.";
    }

    @Override
    public String screen() {
        return "Starter Questions screen";
    }

    @Override
    public Set<QuviRole> readers() {
        return QuviRole.CURATION_READERS;
    }

    // 화면의 저장은 Semantic Layer Editor 만 연다 — Universe Admin·System Admin 이라도 그 역할이 없으면 막힌다.
    @Override
    public Set<QuviRole> editors() {
        return EDITORS;
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.ADD, SettingEdit.UPDATE, SettingEdit.DELETE, SettingEdit.ENABLE, SettingEdit.DISABLE);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("question", "string").requiredOnAdd()
                        .note("The wording the person gave, as they gave it: a pinned Starter Question is written "
                                + "by a person, so do not compose or rephrase one. At most " + StarterQuestion.MAX_LENGTH
                                + " characters. A backed one (backed: true) is reworded only through its Gold case."),
                SettingField.of("position", "integer")
                        .note("1-based place in the list, taken-down ones included. Add without it appends."));
    }

    @Override
    public Object read(SettingScope scope) {
        StarterQuestionBoardDto board = viewService.board(scope.universeId());
        List<Map<String, Object>> rows = new ArrayList<>();
        int position = 1;
        for (StarterQuestionBoardDto.Row r : board.questions()) {
            rows.add(row(r, position++, board.goldUnavailable()));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("questions", rows);
        out.put("maxQuestions", board.maxPerUniverse());
        out.put("maxLength", board.maxLength());
        if (board.goldUnavailable()) {
            out.put("backingUnchecked", "The Gold look up failed, so whether each one is backed is unknown.");
        }
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        StarterQuestionBoardDto board = viewService.board(scope.universeId());
        List<StarterQuestionBoardDto.Row> rows = board.questions();
        if (SettingEdit.ADD.equals(edit.op())) {
            if (edit.id() != null) {
                throw SettingRefusal.invalid("add takes no id — the new Starter Question gets one.");
            }
            if (rows.size() >= StarterQuestion.MAX_PER_UNIVERSE) {
                throw SettingRefusal.invalid("This Universe already has " + rows.size() + " Starter Questions, the most "
                        + "it holds (taken-down ones count). Delete one before adding.");
            }
            String question = question(edit, rows, null);
            Integer position = position(edit, rows.size() + 1);
            List<ConfirmRequiredData.Change> changes = new ArrayList<>();
            changes.add(ConfirmRequiredData.Change.of("question", null, question));
            if (position != null) {
                changes.add(ConfirmRequiredData.Change.of("position", null, position));
            }
            return SettingPlan.of(question, changes).effect(Said.of("effect.starterQuestions.add"));
        }
        int index = indexOf(rows, edit.id());
        StarterQuestionBoardDto.Row target = rows.get(index);
        String op = edit.op();
        if (!SettingEdit.UPDATE.equals(op)) {
            if (!edit.values().isEmpty()) {
                throw SettingRefusal.invalid(op + " takes only the id; to change the wording or place use update.");
            }
            if (!SettingEdit.DELETE.equals(op) && target.active() == SettingEdit.ENABLE.equals(op)) {
                throw new SettingRefusal(ToolResponse.NO_OP_EDIT, "It is already " + shown(target.active())
                        + " — nothing to change.");
            }
            return switch (op) {
                case SettingEdit.DELETE -> SettingPlan.of(target.question(),
                                List.of(ConfirmRequiredData.Change.deleted(target.question())))
                        .effect(Said.of("effect.starterQuestions.delete"))
                        .forAgent("To stop showing it but keep the text, use disable (take down) instead.");
                case SettingEdit.ENABLE -> SettingPlan.of(target.question(), List.of(shownChange(target, true)));
                default -> SettingPlan.of(target.question(), List.of(shownChange(target, false)))
                        .effect(Said.of("effect.starterQuestions.disable"));
            };
        }
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        if (edit.has("question")) {
            String question = question(edit, rows, target.starterQuestionId());
            if (!question.equals(target.question())) {
                // gold 가 뒷받침하는 문구는 그 gold 의 발화다 — 서비스도 거절한다(SQ-I13). 못 읽었으면 누름에서 서비스가 잰다.
                if (target.gold() != null) {
                    throw SettingRefusal.invalid("This Starter Question is backed by a Gold case, so its wording "
                            + "changes only with that Gold case: reword the Gold question in Eval and it follows "
                            + "on merge.");
                }
                changes.add(ConfirmRequiredData.Change.of("question", target.question(), question));
            }
        }
        Integer position = position(edit, rows.size());
        if (position != null && position != index + 1) {
            changes.add(ConfirmRequiredData.Change.of("position", index + 1, position));
        }
        return SettingPlan.of(target.question(), changes);
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        Long universeId = scope.universeId();
        scopeGuard.requireUniverse(universeId);
        Long id;
        switch (edit.op()) {
            case SettingEdit.ADD -> {
                id = service.add(universeId, edit.text("question")).getStarterQuestionId();
                moveTo(universeId, id, edit);
            }
            case SettingEdit.UPDATE -> {
                Long rowId = Long.valueOf(edit.id().strip());
                id = rowId;
                String current = service.listAll(universeId).stream().filter(q -> q.getStarterQuestionId().equals(rowId))
                        .map(StarterQuestion::getQuestion).findFirst().orElse(null);
                // 같은 문구를 다시 보내면 고치지 않는다 — 뒷받침된 문항은 서비스가 문구와 무관하게 고치기를 거절한다.
                if (edit.has("question") && !edit.text("question").trim().equals(current)) {
                    service.edit(universeId, id, edit.text("question"));
                }
                moveTo(universeId, id, edit);
            }
            case SettingEdit.ENABLE, SettingEdit.DISABLE -> {
                id = Long.valueOf(edit.id().strip());
                service.setActive(id, SettingEdit.ENABLE.equals(edit.op()));
            }
            default -> {
                id = Long.valueOf(edit.id().strip());
                service.delete(id);
                return Map.of("deleted", String.valueOf(id));
            }
        }
        StarterQuestionBoardDto board = viewService.board(universeId);
        for (int i = 0; i < board.questions().size(); i++) {
            if (board.questions().get(i).starterQuestionId().equals(id)) {
                return row(board.questions().get(i), i + 1, board.goldUnavailable());
            }
        }
        return Map.of("id", String.valueOf(id));
    }

    // 화면의 옮기기는 한 칸씩이다 — 같은 손잡이를 거리만큼 눌러 자리를 맞춘다(SQ-C2: 자리는 지금 목록에서의 자리로 다시 매긴다).
    private void moveTo(Long universeId, Long id, SettingEdit edit) {
        if (!edit.has("position")) {
            return;
        }
        int target = ((Number) edit.value("position")).intValue() - 1;
        List<StarterQuestion> ordered = service.listAll(universeId);
        int index = -1;
        for (int i = 0; i < ordered.size(); i++) {
            if (ordered.get(i).getStarterQuestionId().equals(id)) {
                index = i;
            }
        }
        for (int i = index; index >= 0 && i > target; i--) {
            service.moveUp(id);
        }
        for (int i = index; index >= 0 && i < target; i++) {
            service.moveDown(id);
        }
    }

    private static Map<String, Object> row(StarterQuestionBoardDto.Row r, int position, boolean goldUnavailable) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", String.valueOf(r.starterQuestionId()));
        row.put("position", position);
        row.put("question", r.question());
        row.put("shown", r.active());
        row.put("backed", goldUnavailable ? null : r.gold() != null);
        if (r.gold() != null) {
            // 뒷받침된 문구는 그 Gold case 로만 바뀐다 — 어느 case 인지 알아야 ReadEval 로 찾아간다.
            Map<String, Object> gold = new LinkedHashMap<>();
            gold.put("evalCaseId", r.gold().evalCaseId());
            gold.put("displayNo", r.gold().displayNo());
            row.put("goldCase", gold);
        }
        if (r.gold() != null && r.gold().lastRunPassed() != null) {
            row.put("goldLastRunPassed", r.gold().lastRunPassed());
        }
        return row;
    }

    private static String shown(boolean active) {
        return active ? "shown" : "taken down";
    }

    private static ConfirmRequiredData.Change shownChange(StarterQuestionBoardDto.Row target, boolean next) {
        return ConfirmRequiredData.Change.of("shown", shownValue(target.active()), shownValue(next));
    }

    private static CardValue shownValue(boolean active) {
        return CardValue.word(active ? "value.shown" : "value.takenDown");
    }

    private static int indexOf(List<StarterQuestionBoardDto.Row> rows, String id) {
        for (int i = 0; id != null && i < rows.size(); i++) {
            if (String.valueOf(rows.get(i).starterQuestionId()).equals(id.strip())) {
                return i;
            }
        }
        throw SettingRefusal.notFound("Starter Question in this Universe", id);
    }

    // 서비스의 normalize·중복 검사와 같은 규칙 — 내려 둔 문항까지 같은 문구를 막는다(SQ-I6 · SQ-I7).
    private static String question(SettingEdit edit, List<StarterQuestionBoardDto.Row> rows, Long self) {
        Object raw = edit.value("question");
        if (raw != null && !(raw instanceof String)) {
            throw SettingRefusal.invalid("question is a string.");
        }
        String body = raw == null ? "" : ((String) raw).trim();
        if (body.isEmpty()) {
            throw SettingRefusal.missing("question is required and cannot be blank.");
        }
        if (body.length() > StarterQuestion.MAX_LENGTH) {
            throw SettingRefusal.invalid("question is " + body.length() + " characters; at most "
                    + StarterQuestion.MAX_LENGTH + ".");
        }
        for (StarterQuestionBoardDto.Row r : rows) {
            if (!r.starterQuestionId().equals(self) && r.question().equals(body)) {
                throw SettingRefusal.invalid("Starter Question id " + r.starterQuestionId() + " already has this wording"
                        + (r.active() ? "." : " (taken down — enable it instead)."));
            }
        }
        return body;
    }

    private static Integer position(SettingEdit edit, int max) {
        if (!edit.has("position")) {
            return null;
        }
        Object v = edit.value("position");
        if (!(v instanceof Number n) || n.doubleValue() != Math.rint(n.doubleValue()) || n.intValue() < 1
                || n.intValue() > max) {
            throw SettingRefusal.invalid("position is a whole number from 1 to " + max + ".");
        }
        return n.intValue();
    }
}
