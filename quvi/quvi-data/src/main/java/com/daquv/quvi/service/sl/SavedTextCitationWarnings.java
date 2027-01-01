package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.DescriptionCitationWarning;
import com.daquv.quvi.dto.sl.DescriptionCitationWarning.Kind;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.expr.ExprComments;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 화면 저장이 바꾼 글(설명·Expression·Join 의 주석·Universe 소유 custom context 본문)의 인용 경고. operator 편집 도구의
 * {@code descriptionWarnings} 와 같은 검사다 — 저장은 막지 않으므로 저장 응답에 실어 사람에게 보인다.
 *
 * <p>저장 전 글은 저장 <b>전에</b> 읽어 둔다: 저장 뒤에 읽으면 저장한 글이라 언제나 "그대로" 다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SavedTextCitationWarnings {

    private final SemanticLayerService semanticLayerService;
    private final SemanticTableRepository tableRepository;
    private final SemanticExpressionRepository expressionRepository;
    private final SemanticJoinRepository joinRepository;
    private final ColumnDescriptionHelper columnDescriptionHelper;

    /**
     * @param before        저장 전의 글. 새로 만든 것이면 null
     * @param saved         저장된 글 — 이름 바꾸기가 고친 자기 인용까지 든 것
     * @param ownerColumnId 컬럼 설명이면 그 컬럼(자기 이름은 경고하지 않는다), 아니면 null
     */
    public List<DescriptionCitationWarning> of(Long versionId, String before, String saved, Long ownerColumnId) {
        // 그대로인 글의 경고는 그 글을 저장할 때 이미 나갔다 — 이름만 고친 저장마다 같은 경고가 다시 뜨면 고친 것이 안 먹은 것으로 읽힌다
        if (saved == null || saved.isBlank() || Objects.equals(before, saved)) return List.of();
        try {
            List<DescriptionCitationWarning> warnings = warnings(versionId, saved, ownerColumnId);
            if (before == null || before.isBlank() || warnings.stream().noneMatch(w -> w.kind() == Kind.UNCITED)) {
                return warnings;
            }
            // 인용 없이 쓴 이름은 고장이 아니라 제안이고, 값으로 쓴 이름이면 그대로 두는 것이 맞다 — 글의 다른 데를 고칠 때마다
            // 원래 있던 제안이 경고로 다시 뜨면 저장이 잘못된 것으로 읽힌다. 대상 없는 인용은 고장이라 그대로 매번 말한다
            Set<String> standing = uncitedNames(versionId, before, ownerColumnId);
            return warnings.stream()
                    .filter(w -> w.kind() != Kind.UNCITED || !standing.contains(w.text()))
                    .toList();
        } catch (RuntimeException e) {
            // 저장은 끝났다 — 검사가 실패했다고 저장을 실패로 돌려보내면 사람은 같은 저장을 되풀이한다
            log.warn("인용 경고 산출 실패 — 경고 없이 응답한다: versionId={}, {}", versionId, e.toString());
            return List.of();
        }
    }

    public String tableDescription(Long versionId, Long tableId) {
        return tableRepository.findById(new SemanticTable.PK(tableId, versionId))
                .map(SemanticTable::getDescription).orElse(null);
    }

    public String columnDescription(Long versionId, Long columnId) {
        return columnDescriptionHelper.read(versionId, columnId);
    }

    public String expressionComment(Long versionId, Long expressionId) {
        return expressionRepository.findById(new SemanticExpression.PK(expressionId, versionId))
                .map(x -> ExprComments.text(x.getExpr())).orElse(null);
    }

    public String joinComment(Long versionId, Long joinId) {
        return joinRepository.findById(new SemanticJoin.PK(joinId, versionId))
                .map(j -> ExprComments.text(j.getExpr())).orElse(null);
    }

    private Set<String> uncitedNames(Long versionId, String text, Long ownerColumnId) {
        List<DescriptionCitationChecker.Finding> findings =
                semanticLayerService.checkDescriptionCitations(versionId, text, ownerColumnId);
        if (findings == null) return Set.of();
        return findings.stream()
                .filter(f -> f.kind() == DescriptionCitationChecker.FindingKind.UNCITED)
                .map(DescriptionCitationChecker.Finding::text)
                .collect(Collectors.toSet());
    }

    private List<DescriptionCitationWarning> warnings(Long versionId, String saved, Long ownerColumnId) {
        List<DescriptionCitationChecker.Finding> findings =
                semanticLayerService.checkDescriptionCitations(versionId, saved, ownerColumnId);
        if (findings == null || findings.isEmpty()) return List.of();
        Set<String> memoryTitles = findings.stream().anyMatch(f -> f.kind() == DescriptionCitationChecker.FindingKind.BROKEN)
                ? semanticLayerService.getSemanticContextMemoryTitles(versionId) : Set.of();
        List<DescriptionCitationWarning> out = new ArrayList<>(findings.size());
        for (DescriptionCitationChecker.Finding f : findings) {
            Kind kind = switch (f.kind()) {
                case UNCITED -> Kind.UNCITED;
                case BROKEN -> memoryTitles.contains(f.text()) ? Kind.MEMORY : Kind.BROKEN;
                case INACTIVE -> Kind.INACTIVE;
            };
            out.add(new DescriptionCitationWarning(kind, f.text(), f.suggestion()));
        }
        return out;
    }
}
