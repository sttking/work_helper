package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.sl.DescriptionCitationChecker;
import com.daquv.quvi.service.sl.DescriptionCitationChecker.FindingKind;
import com.daquv.quvi.service.sl.SemanticLayerService;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 편집 도구가 저장한 설명의 인용 경고를 agent 가 읽을 문장으로. 저장은 이미 끝났다 — agent 가 고쳐 다시 저장할지
 * 운영자와 정하라는 신호다. 검사가 실패하면 경고 없이 편집 응답은 그대로 낸다 — 저장된 편집을 실패로 돌리면 agent 는
 * 운영자에게 실패라 전하거나 같은 편집을 되풀이한다.
 */
@Slf4j
final class DescriptionCitationWarnings {

    // 여러 테이블에 있는 컬럼 이름(EDPS_CSN 등)은 후보가 수십이다 — 앞의 몇 개만 보인다
    private static final int MAX_SUGGESTIONS = 3;

    private static final String SAVED = "The text is already saved.";

    private DescriptionCitationWarnings() {
    }

    static List<String> of(SemanticLayerService service, Long versionId, String description) {
        return of(service, versionId, description, null);
    }

    /** @param ownerColumnId 컬럼 설명이면 그 컬럼 — 자기 이름은 경고하지 않는다 */
    static List<String> of(SemanticLayerService service, Long versionId, String description, Long ownerColumnId) {
        if (description == null || description.isBlank()) return List.of();
        try {
            return warnings(service, versionId, description, ownerColumnId);
        } catch (RuntimeException e) {
            log.warn("descriptionWarnings 산출 실패 — 경고 없이 응답한다: {}", e.toString());
            return List.of();
        }
    }

    private static List<String> warnings(SemanticLayerService service, Long versionId, String description,
                                         Long ownerColumnId) {
        List<DescriptionCitationChecker.Finding> findings =
                service.checkDescriptionCitations(versionId, description, ownerColumnId);
        if (findings == null || findings.isEmpty()) return List.of();
        // memory 이름은 대상이 없는 인용 하나로 걸린다 — 그때만 읽는다
        Set<String> memoryTitles = findings.stream().anyMatch(f -> f.kind() == FindingKind.BROKEN)
                ? service.getSemanticContextMemoryTitles(versionId) : Set.of();
        List<String> out = new ArrayList<>(findings.size());
        for (DescriptionCitationChecker.Finding f : findings) {
            out.add(switch (f.kind()) {
                // 글자만 맞춰 본 판정이라 값(따옴표 속 코드)이나 산문도 걸린다 — 고치라고만 하면 고칠 수 없는 경우에
                // agent 가 같은 저장을 되풀이한다
                case UNCITED -> "Name '" + f.text() + "' is written without a citation. The text is already saved; "
                        + "if '" + f.text() + "' refers to that table or column, saving it again as "
                        + suggest(f.suggestion()) + " lets a rename update it. If it is a value (such as a quoted "
                        + "code) or ordinary prose, leave it as is.";
                case BROKEN -> memoryTitles.contains(f.text())
                        ? "Citation [[" + f.text() + "]] names a Semantic Context memory, and a memory cannot be "
                                + "cited — of Semantic Context, only a Skill can. " + SAVED
                        : "Citation [[" + f.text() + "]] points to no table, column, Expression, Join or Semantic "
                                + "Context Skill in this version. " + SAVED;
                case INACTIVE -> "Citation [[" + f.text()
                        + "]] points to a column that is off the query surface (EXCLUDED or DEPRECATED). " + SAVED;
            });
        }
        return out;
    }

    private static String suggest(List<String> suggestions) {
        if (suggestions.size() == 1) return suggestions.get(0);
        List<String> head = suggestions.subList(0, Math.min(MAX_SUGGESTIONS, suggestions.size()));
        String more = suggestions.size() > head.size() ? " (" + (suggestions.size() - head.size()) + " more)" : "";
        return "one of " + String.join(", ", head) + more;
    }
}
