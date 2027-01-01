package com.daquv.quvi.agent.tool;

import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;

import java.util.Map;
import java.util.Optional;

/**
 * physical 이름도 받는 Semantic Layer 편집 tool 의 Audit Log 대상 — 인자가 풀린 항목의 이름으로, 공통 입구(AuditTargetNamer)가
 * 같은 항목에 다는 대상과 같은 글자다. 인자 글자를 그대로 두면 physical 이름으로 부른 호출의 줄이 Semantic Table 화면의
 * 거르기에서 빠진다. 풀리지 않으면 빈 값 — dispatcher 가 인자 글자로 남긴다.
 */
final class SemanticItemAuditTarget {

    private SemanticItemAuditTarget() {
    }

    static Optional<String> table(SemanticTableRepository tableRepository, Long versionId,
                                  Map<String, Object> arguments) {
        String ref = text(arguments, "tableName");
        if (versionId == null || ref == null) {
            return Optional.empty();
        }
        return SemanticIdentityHelper.resolveTable(tableRepository, versionId, ref)
                .map(table -> "table " + SemanticIdentityHelper.forTable(table));
    }

    static Optional<String> column(SemanticTableRepository tableRepository, SemanticColumnRepository columnRepository,
                                   Long versionId, Map<String, Object> arguments) {
        String ref = text(arguments, "columnName");
        if (versionId == null || ref == null) {
            return Optional.empty();
        }
        ColumnRefResolver.Resolved resolved = ColumnRefResolver.resolve(tableRepository, columnRepository, versionId, ref);
        return resolved.ok() ? Optional.of("column " + resolved.displayName()) : Optional.empty();
    }

    private static String text(Map<String, Object> arguments, String key) {
        return arguments != null && arguments.get(key) instanceof String s && !s.isBlank() ? s.trim() : null;
    }
}
