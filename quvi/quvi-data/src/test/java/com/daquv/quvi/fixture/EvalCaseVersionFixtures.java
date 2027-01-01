package com.daquv.quvi.fixture;

import com.daquv.quvi.service.branchcontext.BranchContextService;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.eval.EvalCaseVersionService;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/** Eval Case 가 version 축에 선 뒤의 test 준비물 — Branch 하나를 열거나, 한 version 만 있는 것처럼 구는 mock. */
public final class EvalCaseVersionFixtures {

    private EvalCaseVersionFixtures() {}

    /** Universe 마다 Branch 하나 — Eval Case 는 Branch 에만 쓸 수 있다. test 인스턴스 하나의 수명으로 쓴다. */
    public static final class Branches {
        private final SlVersionService versions;
        private final Map<Long, Long> byUniverse = new HashMap<>();

        public Branches(SlVersionService versions) {
            this.versions = versions;
        }

        public Long of(Long universeId) {
            return byUniverse.computeIfAbsent(universeId, u -> {
                // 테스트 Universe 는 main 없이 태어나기도 한다 — Branch 는 main 에서 갈라진다.
                if (versions.findMainVersionForUniverse(u).isEmpty()) {
                    versions.createVersionForUniverse(u, "init");
                }
                LayerVersion branch = versions.createBranchForUniverse(u,
                        "tc-" + UUID.randomUUID().toString().substring(0, 8), "test cases", "tester");
                return branch.getVersionId();
            });
        }
    }

    /**
     * 그 사람을 Universe 의 새 Branch 에 세운다.
     *
     * @return 그 Branch 의 versionId
     */
    public static Long standOnBranch(SlVersionService versions, BranchContextService branches,
                                     String userId, Long universeId) {
        Long branch = new Branches(versions).of(universeId);
        branches.switchBranchForUser(userId, universeId, branch);
        return branch;
    }

    /**
     * 모든 케이스가 한 version({@code versionId})에 있는 것처럼 구는 mock. 다른 version 의 id 는 없다 —
     * 짝 찾기는 항등이고 그 version 에 없는 id 는 빠진다.
     */
    @SuppressWarnings("unchecked")
    public static EvalCaseVersionService oneVersion(Long versionId, List<EvalCase> cases) {
        EvalCaseVersionService svc = mock(EvalCaseVersionService.class);
        Map<Integer, EvalCase> byId = cases.stream()
                .collect(Collectors.toMap(EvalCase::getId, Function.identity(), (a, b) -> a, LinkedHashMap::new));
        lenient().when(svc.readVersion(any(), any()))
                .thenAnswer(inv -> inv.getArgument(0) != null ? inv.getArgument(0) : versionId);
        lenient().when(svc.translateToVersion(any(), any())).thenAnswer(inv -> {
            Map<Integer, Integer> out = new LinkedHashMap<>();
            for (Integer id : (Collection<Integer>) inv.getArgument(0)) {
                if (byId.containsKey(id)) out.put(id, id);
            }
            return out;
        });
        lenient().when(svc.displayNosInVersion(any(), any())).thenAnswer(inv -> {
            Map<Integer, Integer> out = new HashMap<>();
            for (Integer id : (Collection<Integer>) inv.getArgument(0)) {
                EvalCase t = byId.get(id);
                if (t != null) out.put(id, t.getDisplayNo());
            }
            return out;
        });
        return svc;
    }
}
