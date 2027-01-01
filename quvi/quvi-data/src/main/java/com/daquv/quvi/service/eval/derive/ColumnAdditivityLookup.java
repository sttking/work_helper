package com.daquv.quvi.service.eval.derive;

import com.daquv.quvi.entity.ColumnAdditivity;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 결과 열이 되짚인 (테이블, 컬럼) → semantic column → 가산성. 되짚기에 실패하면 empty(=미선언) 다.
 *
 * <p>pred 는 에이전트가 쓴 문장이라 semantic table·semantic column 의 이름으로, gold 는 쓴 대로 semantic 이름이거나 물리 이름이다 — 둘 다 받는다.
 *
 * <p>⛔ manifest 를 거치지 않는다 — 가산성은 질의 경로에 실리지 않는 축이라 manifest 에
 * 없다. 여기서 레포지토리를 직접 읽는 것이 그 결정의 결과다.
 */
@Component
@RequiredArgsConstructor
public class ColumnAdditivityLookup {

    private final SemanticTableRepository semanticTableRepository;
    private final SemanticColumnRepository semanticColumnRepository;

    public ResultDerivability.AdditivityLookup forVersion(Long versionId) {
        return (table, column) -> lookup(versionId, table, column);
    }

    private Optional<ColumnAdditivity> lookup(Long versionId, String table, String column) {
        if (versionId == null) return Optional.empty();
        // 후보가 여럿이면(테이블을 모르거나 물리 테이블이 여러 semantic table 에 걸릴 때) 전부 같은 가산성을 선언했을 때만
        // 정한다. 선언 없는 후보가 하나라도 있으면 미선언이다 — 그 열이 실제로 그 후보에서 왔으면, 다른 후보의 선언으로
        // 판정할 수 없는 값을 합산하는 셈이다. 서로 다른 선언도 하나로 정할 수 없어 미선언이다.
        ColumnAdditivity found = null;
        for (SemanticColumn candidate : SemanticIdentityHelper.resolveColumnCandidates(
                semanticTableRepository, semanticColumnRepository, versionId, table, column)) {
            ColumnAdditivity additivity = candidate.getAdditivity();
            if (additivity == null) return Optional.empty();
            if (found != null && found != additivity) return Optional.empty();
            found = additivity;
        }
        return Optional.ofNullable(found);
    }
}
