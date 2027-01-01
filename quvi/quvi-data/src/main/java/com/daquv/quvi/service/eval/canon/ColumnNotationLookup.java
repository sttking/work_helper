package com.daquv.quvi.service.eval.canon;

import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 결과 열이 되짚인 (테이블, 컬럼) → semantic column → Notation. 되짚기에 실패하면 empty(=미선언) 다.
 *
 * <p>pred 는 에이전트가 쓴 문장이라 semantic table·semantic column 의 이름으로, gold 는 쓴 대로 semantic 이름이거나 물리 이름이다 — 둘 다 받는다.
 *
 * <p>⛔ manifest 를 거치지 않는다 — Notation 은 질의 경로에 실리지 않는 축이라 manifest 에 없다.
 */
@Component
@RequiredArgsConstructor
public class ColumnNotationLookup {

    private final SemanticTableRepository semanticTableRepository;
    private final SemanticColumnRepository semanticColumnRepository;

    public DeclaredNotation.Lookup forVersion(Long versionId) {
        return (table, column) -> lookup(versionId, table, column);
    }

    private Optional<String> lookup(Long versionId, String table, String column) {
        if (versionId == null) return Optional.empty();
        // 후보가 여럿이면(테이블을 모르거나 물리 테이블이 여러 semantic table 에 걸릴 때) 전부 같은 Notation 을 선언했을 때만
        // 정한다. 선언 없는 후보가 하나라도 있으면 미선언이다 — 그 열이 실제로 그 후보에서 왔으면, SQL 이 읽지도 않은 테이블의
        // 선언으로 다른 표기를 같게 만드는 셈이다. 서로 다른 선언도 하나로 정할 수 없어 미선언이다.
        String found = null;
        for (SemanticColumn candidate : SemanticIdentityHelper.resolveColumnCandidates(
                semanticTableRepository, semanticColumnRepository, versionId, table, column)) {
            String notation = candidate.getNotation();
            if (notation == null || notation.isBlank()) return Optional.empty();
            if (found != null && !found.equals(notation)) return Optional.empty();
            found = notation;
        }
        return Optional.ofNullable(found);
    }
}
