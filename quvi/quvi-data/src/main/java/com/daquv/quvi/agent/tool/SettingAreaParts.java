package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.agent.tool.settings.SettingArea;
import com.daquv.quvi.agent.tool.settings.SettingEdit;
import com.daquv.quvi.config.security.QuviRole;

/** 영역마다 붙은 화면의 기록과 버튼 — 설정 읽기와 카드 가 같은 목록을 본다. */
final class SettingAreaParts {

    static final Function<SettingAreaPart, List<SettingAction>> VIEWS = SettingAreaPart::views;
    static final Function<SettingAreaPart, List<SettingAction>> BUTTONS = SettingAreaPart::buttons;

    private final List<SettingAreaPart> parts;

    SettingAreaParts(List<SettingAreaPart> parts) {
        this.parts = List.copyOf(parts);
    }

    static SettingAreaParts none() {
        return new SettingAreaParts(List.of());
    }

    /** 영역의 op — 설정 값의 op 뒤에 화면 버튼의 op, 시험 버튼이 있으면 끝에 test. */
    List<String> ops(SettingArea area) {
        List<String> out = new ArrayList<>(area.ops());
        out.addAll(names(area, BUTTONS));
        if (!area.tests().isEmpty()) {
            out.add(SettingEdit.TEST);
        }
        return out;
    }

    List<SettingAction> of(SettingArea area, Function<SettingAreaPart, List<SettingAction>> kind) {
        List<SettingAction> out = new ArrayList<>();
        parts.stream().filter(p -> p.area().equals(area.name())).forEach(p -> out.addAll(kind.apply(p)));
        return out;
    }

    List<String> names(SettingArea area, Function<SettingAreaPart, List<SettingAction>> kind) {
        return of(area, kind).stream().map(SettingAction::name).toList();
    }

    /** 영역을 읽지 않는 사람이 읽는 그 영역의 view — {@link SettingAreaPart#viewReaders} 가 그 사람의 역할을 연 것. */
    List<SettingAction> viewsOpenTo(SettingArea area, Set<QuviRole> held) {
        List<SettingAction> out = new ArrayList<>();
        parts.stream().filter(p -> p.area().equals(area.name()) && held.stream().anyMatch(p.viewReaders()::contains))
                .forEach(p -> out.addAll(p.views()));
        return out;
    }

    /** @return 그 영역에서 그 이름의 view(또는 버튼)를 가진 것. 없으면 null */
    SettingAreaPart find(SettingArea area, String name, Function<SettingAreaPart, List<SettingAction>> kind) {
        for (SettingAreaPart p : parts) {
            if (p.area().equals(area.name()) && kind.apply(p).stream().anyMatch(a -> a.name().equals(name))) {
                return p;
            }
        }
        return null;
    }

    /** @return {@link #find} 가 돌려준 것의 그 이름 — 없으면 null */
    static SettingAction action(SettingAreaPart part, String name, Function<SettingAreaPart, List<SettingAction>> kind) {
        return kind.apply(part).stream().filter(a -> a.name().equals(name)).findFirst().orElse(null);
    }
}
