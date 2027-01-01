package com.daquv.quvi.agent.common.tool;

import com.daquv.quvi.agent.common.tool.BranchWriteTools;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.config.bootstrap.SeedManifest;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * agent 의 node 에 링크하지 않았어도 링크된 도구와 함께 서는 도구 — 쓰는 도구 곁의 CreateBranch, seed manifest 가 짝으로 적은
 * 읽기 도구({@code standsWith}). 실제 agent 와 그것을 화면에 비추는 자리가 같은 규칙을 보게 한 곳에 둔다.
 */
public final class StandingTools {

    private StandingTools() {
    }

    /**
     * @param admit 함께 세울지 — 역할·{@code keep} 을 재는 자리. 받지 않은 이름은 그 짝도 세우지 않는다
     * @return {@code present} 에 없는, 함께 서는 이름. CreateBranch 가 먼저다
     */
    public static List<String> standingWith(Collection<String> present, Predicate<String> admit) {
        Set<String> seen = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        seen.addAll(present);
        List<String> carriers = new ArrayList<>(present);
        List<String> out = new ArrayList<>();
        // main 은 보호돼 Branch 를 열어야 쓴다 — 링크로만 실으면 CreateBranch 를 링크하지 않은 배포의 agent 는 아무것도 쓰지 못한다.
        String createBranch = ToolName.CREATE_BRANCH.wire();
        if (present.stream().anyMatch(BranchWriteTools::writesWithCards) && seen.add(createBranch)
                && admit.test(createBranch)) {
            out.add(createBranch);
            carriers.add(createBranch);
        }
        // 쓰는 도구의 입력(Issue id, Branch 의 versionId)은 짝인 읽기 도구의 결과에서 온다. 기존 배포에는 새 도구가 저절로
        // 링크되지 않아, 링크로만 실으면 쓰기만 남은 node 가 생긴다.
        Map<String, List<String>> companions = SeedManifest.readSeededToolCompanions();
        for (String carrier : carriers) {
            for (String companion : companions.getOrDefault(carrier, List.of())) {
                if (seen.add(companion) && admit.test(companion)) {
                    out.add(companion);
                }
            }
        }
        return out;
    }
}
