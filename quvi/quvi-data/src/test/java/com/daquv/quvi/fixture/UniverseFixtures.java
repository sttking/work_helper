package com.daquv.quvi.fixture;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;

/**
 * 저장된 DbSource 하나를 든 Universe 를 행으로 바로 세운다 — <b>active main 은 없다</b>. 조립
 * ({@code UniverseCrudService.create})은 System Admin 신원과 표준 context 채우기를 요구해, Eval Case 만 보는
 * test 에 그 비용을 지우지 않으려고 둔다. main 이 필요하면 호출자가 연다({@link EvalCaseVersionFixtures.Branches}).
 */
public final class UniverseFixtures {

    private UniverseFixtures() {
    }

    /** @return 새 Universe 의 id */
    public static Long holding(UniverseRepository universes, UniverseSourceRepository bindings,
                               DbSource savedConnection) {
        Universe universe = universes.save(Universe.builder()
                .name("test-universe-db-" + savedConnection.getId())
                .build());
        bindings.save(UniverseSource.builder()
                .universeId(universe.getUniverseId())
                .sourceKind(UniverseSourceKind.DB)
                .sourceId(savedConnection.getId())
                .build());
        return universe.getUniverseId();
    }
}
