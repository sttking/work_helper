package com.daquv.quvi.service.setup;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.config.bootstrap.SeedLoader;
import com.daquv.quvi.dto.setup.ContextRepairDto;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-14, 설치 흐름의 context 복구({@code POST /setup/context/repair})가 PR 이 열린 Branch 에도
 *          표준 context 를 다시 써, 승인자가 검토하던 Branch 의 내용이 검토 중에 바뀌었다.
 *
 *          잠그는 주장: context 복구는 PR 이 열린 Branch 를 한 글자도 바꾸지 않고 그 이름을 돌려준다. main 과 살아 있는
 *          (PR 이 없는) Branch 는 여전히 채운다.
 *
 * Rule: SV-I13
 */
// SeedLoaderTest 와 같은 DB·같은 컨텍스트를 쓴다 — 기동 seed 가 커밋한 행을 공유 DB 에 남기지 않게.
@TestPropertySource(properties = {
        TestDatabases.OWN + "seed-loader" + TestDatabases.OPTIONS
})
class SetupRepairLeavesOpenPrTest extends BaseUniverseIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String USER = "repair-user";
    private static final String GAP = "GetTableSchema";

    @Autowired private SetupService setupService;
    @Autowired private SeedLoader seedLoader;
    @Autowired private SlVersionService versionService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private ToolMainRepository toolMainRepository;
    @Autowired private UserRepository userRepository;

    private Long universeId;

    @BeforeEach
    void rangeMissingAStandardTool() {
        universeId = universeIdFor(DB_CONN_ID);
        Long main = versionService.createVersionForUniverse(universeId, "repair test").getVersionId();
        seedLoader.seedInto(main);
        // 부팅 seed 를 꺼 둔 배포에서 태어난 범위 — 표준 도구 하나가 main 에 없다.
        toolMainRepository.delete(toolMainRepository.findByVersionIdAndToolName(main, GAP).orElseThrow());
        User user = User.builder().userId(USER).userNm("repair").build();
        user.assignUniverse(universeId);
        userRepository.save(user);
    }

    @Test
    void repairLeavesABranchUnderReviewAsItWas() {
        Long underReview = branch("under-review", LayerVersionStatus.PR_OPEN);
        Long working = branch("working", LayerVersionStatus.ACTIVE);
        Map<String, String> reviewed = tools(underReview);

        ContextRepairDto repaired = setupService.repairContext(USER);

        assertThat(repaired.skippedBranches()).containsExactly("under-review");
        assertThat(tools(underReview)).as("승인자가 검토하던 Branch 가 바뀌었다").isEqualTo(reviewed);
        assertThat(tools(working)).containsKey(GAP);
        Long repairedMain = versionService.getMainVersionForUniverse(universeId).getVersionId();
        assertThat(tools(repairedMain)).containsKey(GAP);
    }

    private Long branch(String name, LayerVersionStatus status) {
        LayerVersion branch = versionService.createBranchForUniverse(universeId, name, "t", "tester");
        if (status == LayerVersionStatus.PR_OPEN) branch.openPullRequest(name, null, "tester", LocalDateTime.now());
        return versionRepository.save(branch).getVersionId();
    }

    private Map<String, String> tools(Long versionId) {
        Map<String, String> out = new TreeMap<>();
        for (ToolMain tool : toolMainRepository.findByVersionId(versionId)) {
            out.put(tool.getToolName(), tool.getStatus() + "|" + tool.getDescription() + "|" + tool.getParameters());
        }
        return out;
    }
}
