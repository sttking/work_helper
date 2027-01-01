package com.daquv.quvi.dto.issue;

import com.daquv.quvi.entity.IssueKind;
import com.daquv.quvi.entity.IssueLinkType;

import java.util.Arrays;
import java.util.List;

/** Issue 화면이 고르는 칸에 세우는 값 — enum 이 정본이라 화면이 값을 손으로 적지 않는다. 순서는 enum 선언 순서다. */
public record IssueValueSets(List<String> kinds, List<String> pickableKinds, List<String> linkTypes) {

    public static IssueValueSets current() {
        return new IssueValueSets(
                Arrays.stream(IssueKind.values()).map(Enum::name).toList(),
                Arrays.stream(IssueKind.values()).filter(IssueKind::pickable).map(Enum::name).toList(),
                Arrays.stream(IssueLinkType.values()).map(Enum::name).toList());
    }
}
