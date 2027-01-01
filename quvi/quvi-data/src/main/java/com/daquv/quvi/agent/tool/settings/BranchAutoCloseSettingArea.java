package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.SlVersionController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.sl.BranchAutoCloseRequest;
import com.daquv.quvi.i18n.Said;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Auto-close Rule — Universe 의 "며칠 안 썼으면 닫는다" 하나. 버전 화면의 Auto-close Rule 칸과 같은 컨트롤러 경로를 부른다.
 * 카드는 새 일수로 지금 훑으면 닫힐 Branch 를 함께 보인다(화면의 미리보기와 같다).
 */
@Component
public class BranchAutoCloseSettingArea implements SettingArea {

    static final String IDLE_DAYS = "idleDays";
    static final String PREVIEW_CLOSE = "previewClose";
    private static final int SHOWN = 20;
    private static final int MAX_PREVIEWED = 200;

    // 컨트롤러는 쓸 때 꺼낸다 — 컨트롤러가 기대는 서비스 쪽에서 agent 조립으로 되돌아오는 길이 생겨도 기동이 막히지 않게.
    private final ObjectProvider<SlVersionController> versions;

    public BranchAutoCloseSettingArea(ObjectProvider<SlVersionController> versions) {
        this.versions = versions;
    }

    @Override
    public String name() {
        return "branchAutoClose";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.VERSIONS;
    }

    @Override
    public String summary() {
        return "The Auto-close Rule: closes this Universe's Branches nobody has written to for a number of days.";
    }

    @Override
    public String screen() {
        return "version screen's Auto-close Rule";
    }

    // 버전 화면을 여는 누구나 규칙을 읽는다 — 쓰기만 Universe Admin·System Admin 이다(Universe 의 모든 Branch 에 걸린다).
    @Override
    public Set<QuviRole> readers() {
        return QuviRole.CURATION_READERS;
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.SET);
    }

    // 미리보기는 규칙을 읽는 사람 누구나 본다 — 저장만 Universe Admin·System Admin 이다.
    @Override
    public Set<QuviRole> testers() {
        return readers();
    }

    @Override
    public Map<String, String> tests() {
        return Map.of(PREVIEW_CLOSE, "Lists the open Branches (ACTIVE, no Pull Request) of this Universe that a sweep "
                + "with values.idleDays would close now: versionId, branchName, createdBy, lastActivityAt. Nothing is "
                + "saved or closed.");
    }

    @Override
    public Object test(SettingScope scope, String test, String id, Map<String, Object> values) {
        if (!PREVIEW_CLOSE.equals(test)) {
            return SettingArea.super.test(scope, test, id, values);
        }
        if (id != null) {
            throw SettingRefusal.invalid(PREVIEW_CLOSE + " takes no id; branchAutoClose is one Auto-close Rule.");
        }
        for (String field : values.keySet()) {
            if (!IDLE_DAYS.equals(field)) {
                throw SettingRefusal.invalid(PREVIEW_CLOSE + " takes values.idleDays only, not " + field + ".");
            }
        }
        if (!values.containsKey(IDLE_DAYS) || values.get(IDLE_DAYS) == null) {
            throw SettingRefusal.missing("values.idleDays is required: the days without a write to try, at least 1.");
        }
        Integer days = idleDays(new SettingEdit(SettingEdit.SET, null, values));
        List<Map<String, Object>> closing = dataOf(versions.getObject().previewAutoClose(scope.universeId(), days));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(IDLE_DAYS, days);
        out.put("count", closing == null ? 0 : closing.size());
        out.put("branches", closing == null ? List.of() : closing.stream().limit(MAX_PREVIEWED).toList());
        if (closing != null && closing.size() > MAX_PREVIEWED) {
            out.put("truncated", true);
        }
        return out;
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.of(IDLE_DAYS, "integer").note("Days without a write after which an open Branch "
                + "(ACTIVE, no Pull Request) is closed by the deployment's sweep; at least 1. null removes the rule, "
                + "and then no Branch is closed automatically."));
    }

    @Override
    public Object read(SettingScope scope) {
        Map<String, Object> rule = rule(scope.universeId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(IDLE_DAYS, rule.get(IDLE_DAYS));
        out.put("lastSweptAt", rule.get("lastSweptAt"));
        out.put("nextSweepInMinutes", rule.get("nextSweepInMinutes"));
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        if (edit.id() != null) {
            throw SettingRefusal.invalid("branchAutoClose is one Auto-close Rule; set takes no id.");
        }
        Integer days = idleDays(edit);
        Map<String, Object> rule = rule(scope.universeId());
        Integer now = rule.get(IDLE_DAYS) instanceof Number n ? n.intValue() : null;
        List<Change> changes = Objects.equals(now, days) ? List.of()
                : List.of(Change.of(IDLE_DAYS, daysValue(now), daysValue(days)));
        SettingPlan plan = SettingPlan.of(Said.of("value.autoCloseRule"), changes);
        if (days == null) {
            return plan.lead(Said.of("lead.branchAutoClose.remove"))
                    .effect(Said.all(Said.of("effect.universeNow"), Said.of("effect.branchAutoClose.none")));
        }
        List<Map<String, Object>> closing = dataOf(versions.getObject().previewAutoClose(scope.universeId(), days));
        Object next = rule.get("nextSweepInMinutes");
        return plan.effect(Said.all(Said.of("effect.universeNow"), Said.of("effect.branchAutoClose.reopen"),
                next == null ? null : Said.of("effect.branchAutoClose.nextSweep", "n", next), closing(closing, days)));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        BranchAutoCloseRequest request = new BranchAutoCloseRequest();
        request.setUniverseId(scope.universeId());
        request.setIdleDays(idleDays(edit));
        versions.getObject().saveAutoCloseRule(request);
        return read(scope);
    }

    private Map<String, Object> rule(Long universeId) {
        Map<String, Object> rule = dataOf(versions.getObject().getAutoCloseRule(universeId));
        return rule == null ? Map.of() : rule;
    }

    private static Integer idleDays(SettingEdit edit) {
        if (!edit.has(IDLE_DAYS)) {
            throw SettingRefusal.missing("idleDays is required: a number of days (at least 1), or null to remove the "
                    + "rule.");
        }
        Object v = edit.value(IDLE_DAYS);
        if (v == null) {
            return null;
        }
        if (!(v instanceof Number n) || n.doubleValue() != Math.rint(n.doubleValue()) || n.doubleValue() < 1
                || n.doubleValue() > Integer.MAX_VALUE) {
            throw SettingRefusal.invalid("idleDays is a whole number of days, at least 1, or null to remove the rule; "
                    + "got " + v + ".");
        }
        return n.intValue();
    }

    private static CardValue daysValue(Integer days) {
        return days == null ? CardValue.word("value.noRule") : CardValue.word("value.days", "n", days);
    }

    private static Said closing(List<Map<String, Object>> rows, int days) {
        if (rows == null || rows.isEmpty()) {
            return Said.of("effect.branchAutoClose.closesNone", "days", days);
        }
        Said branches = Said.list(rows.stream().limit(SHOWN).map(r -> Said.of("effect.branchAutoClose.branch", "name",
                r.get("branchName"), "version", r.get("versionId"), "at", r.get("lastActivityAt"))).toList());
        return Said.all(Said.of("effect.branchAutoClose.closes", "n", rows.size(), "days", days, "branches", branches),
                rows.size() > SHOWN ? Said.of("effect.branchAutoClose.more", "n", rows.size() - SHOWN) : null);
    }

    private static <T> T dataOf(ResponseEntity<SuccessResponse<T>> response) {
        return response == null || response.getBody() == null ? null : response.getBody().getData();
    }
}
