package com.daquv.quvi.config.bootstrap;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-11-19, 새 릴리스로 올린 뒤 그 전 릴리스 때의 main 커밋으로 Semantic Layer 를 되돌리자 main 이 옛
 * 표준 context 를 들고 남아, 다 갖춘 Universe 의 채팅 화면이 설치 화면으로 넘어갔다.
 *
 * <p>잠그는 주장: revert 로 선 main 도 재기동 없이 이 릴리스의 표준 prompt·tool·response format 을 빠짐없이 갖춘다.
 *
 * <p>테스트-관리 트랜잭션을 끈다({@code NOT_SUPPORTED}) — revert 가 커밋된 뒤에 맞추므로 실제 커밋이 있어야 보인다.
 *
 * Rule: CTX-I1
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class RevertedMainCarriesTheStandardContextTest extends BaseUniverseIntegrationTest {

    private static final Integer REVERT_CONN = 104;

    @Autowired private SeedLoader seedLoader;
    @Autowired private SlVersionService versionService;
    @Autowired private SlVersionQueryService versionQueryService;
    @Autowired private ToolMainRepository toolMainRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    @Test
    void aMainRevertedToACommitOfAnEarlierReleaseHasEveryStandardEntry() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        Long universeId = universeIdFor(REVERT_CONN);
        Long earlier = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        String newerTool = SeedManifest.toolEntries().get(0).name;
        // 그 전 릴리스의 커밋 — 이 릴리스에서 생긴 표준 도구 하나가 아직 없다.
        tx.executeWithoutResult(s -> {
            seedLoader.seedInto(earlier);
            toolMainRepository.delete(toolMainRepository.findByVersionIdAndToolName(earlier, newerTool).orElseThrow());
        });
        // 새 릴리스의 기동이 main 을 맞춘다.
        tx.executeWithoutResult(s -> seedLoader.seedUniverse(universeId));
        assertThat(seedLoader.countMissingForUniverse(universeId)).isZero();

        LayerVersion reverted = versionService.revertMain("tester", earlier);

        Long main = versionQueryService.findMainVersion(universeId).orElseThrow().getVersionId();
        assertThat(toolMainRepository.findByVersionIdAndToolName(reverted.getVersionId(), newerTool))
                .as("revert 는 그 커밋의 내용을 그대로 되살린다").isEmpty();
        assertThat(seedLoader.countMissingForUniverse(universeId)).isZero();
        assertThat(toolMainRepository.findByVersionIdAndToolName(main, newerTool)).isPresent();
    }
}
