package com.daquv.quvi.migration.boot;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.CodeValue;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.sl.VersionSettingService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.codemapping.CodeAutoValueStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 기동 이관이 자리가 없어 건너뛴 Universe 의 옛 Eval Case·Code Mapping·Document Query·범위 설정 값은
 * 재기동 없이 그 Universe 에 main 이 생기는 순간 그 main 에 실린다.
 *
 * <p>테스트-관리 트랜잭션을 끈다({@code NOT_SUPPORTED}) — main 생성이 커밋된 뒤의 이관은 실제 커밋이 있어야 보인다.
 *
 * Rule: SV-I18
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class LegacyVersionAxisAdoptionTest extends BaseUniverseIntegrationTest {

    private static final Integer ADOPTION_CONN = 99;
    private static final Integer SETTING_ADOPTION_CONN = 100;
    private static final Integer QUERY_ADOPTION_CONN = 101;
    private static final Integer QUERY_COLLIDING_CONN = 102;
    private static final Integer QUERY_MOVING_CONN = 103;

    @Autowired private SlVersionService versionService;
    @Autowired private UniverseConfigRepository universeConfigRepository;
    @Autowired private EvalCaseRepository evalCaseRepository;
    @Autowired private CodeMappingRepository codeMappingRepository;
    @Autowired private CodeValueRepository codeValueRepository;
    @Autowired private VersionSettingService versionSettingService;
    @Autowired private DocumentQueryRepository documentQueryRepository;
    @Autowired private DocumentQueryVersionAxisMigration documentQueryMigration;

    @Test
    void legacyRowsOfAUniverseWithoutAMainAreAdoptedWhenItsMainIsCreated() {
        Long universeId = universeIdFor(ADOPTION_CONN);
        EvalCase legacyCase = evalCaseRepository.save(EvalCase.builder().universeId(universeId).displayNo(1).build());
        CodeMapping legacyMapping = codeMappingRepository.save(CodeMapping.builder()
                .universeId(universeId).columnHint("bank_cd").build());
        codeValueRepository.save(CodeValue.builder().codeMappingId(legacyMapping.getId())
                .name("카카오뱅크").codeValue("090").source(CodeAutoValueStore.MANUAL).build());
        universeConfigRepository.save(UniverseConfig.builder().universeId(universeId).respondentFstringEnabled(false).build());

        Long main = versionService.createVersionForUniverse(universeId, "init").getVersionId();

        assertThat(evalCaseRepository.findById(legacyCase.getId()).orElseThrow().getVersionId()).isEqualTo(main);
        CodeMapping onMain = codeMappingRepository.findByVersionIdAndColumnHint(main, "bank_cd").orElseThrow();
        assertThat(codeValueRepository.findByCodeMappingIdOrderByName(onMain.getId()))
                .extracting(CodeValue::getName).containsExactly("카카오뱅크");
        assertThat(codeMappingRepository.findById(legacyMapping.getId())).isEmpty();
        assertThat(universeConfigRepository.findById(universeId).orElseThrow().getRespondentFstringEnabled()).isNull();
    }

    // 2026-10-14: main 이 나중에 생긴 옛 Universe 는 version 설정이 어느 version 으로도 옮겨지지 않아 제품 기본값으로 돌았다.
    @Test
    void legacySettingsOfAUniverseWithoutAMainLandOnItsFirstMain() {
        Long universeId = universeIdFor(SETTING_ADOPTION_CONN);
        universeConfigRepository.save(UniverseConfig.builder().universeId(universeId)
                .tableTopK(12).evalGlobalTolerance(0.5).build());

        Long main = versionService.createVersionForUniverse(universeId, "init").getVersionId();

        assertThat(versionSettingService.read(main).path("tableTopK").asInt()).isEqualTo(12);
        assertThat(versionSettingService.read(main).path("evalGlobalTolerance").asDouble()).isEqualTo(0.5);
        assertThat(universeConfigRepository.findById(universeId).orElseThrow().getTableTopK()).isNull();
    }

    @Test
    void legacyDocumentQueriesOfAUniverseWithoutAMainLandOnItsFirstMain() {
        Long universeId = universeIdFor(QUERY_ADOPTION_CONN);
        DocumentQuery legacy = legacyQuery(universeId, QUERY_ADOPTION_CONN, "thread");

        Long main = versionService.createVersionForUniverse(universeId, "init").getVersionId();

        DocumentQuery moved = documentQueryRepository.findById(legacy.getId()).orElseThrow();
        assertThat(moved.getVersionId()).isEqualTo(main);
        assertThat(moved.getRef()).isEqualTo(legacy.getId());
    }

    // 한 Universe 의 같은 이름 충돌이 기동을 막거나 다른 Universe 의 이동을 되돌리지 않는다.
    @Test
    void aNameCollisionInOneUniverseDoesNotStopTheStartupMoveOfAnother() {
        Long colliding = universeIdFor(QUERY_COLLIDING_CONN);
        Long collidingMain = versionService.createVersionForUniverse(colliding, "init").getVersionId();
        documentQueryRepository.save(DocumentQuery.builder().universeId(colliding).versionId(collidingMain).ref(0L)
                .universeSourceId(universeSourceIdFor(QUERY_COLLIDING_CONN)).name("thread")
                .keyColumns("doc_key").hasUpdatedAt(false).build());
        DocumentQuery stranded = legacyQuery(colliding, QUERY_COLLIDING_CONN, "thread");
        Long moving = universeIdFor(QUERY_MOVING_CONN);
        Long movingMain = versionService.createVersionForUniverse(moving, "init").getVersionId();
        DocumentQuery movable = legacyQuery(moving, QUERY_MOVING_CONN, "thread");

        documentQueryMigration.run(null);

        assertThat(documentQueryRepository.findById(stranded.getId()).orElseThrow().getVersionId()).isNull();
        assertThat(documentQueryRepository.findById(movable.getId()).orElseThrow().getVersionId()).isEqualTo(movingMain);
    }

    private DocumentQuery legacyQuery(Long universeId, Integer connectionId, String name) {
        return documentQueryRepository.save(DocumentQuery.builder().universeId(universeId).ref(0L)
                .universeSourceId(universeSourceIdFor(connectionId)).name(name)
                .keyColumns("doc_key").hasUpdatedAt(false).build());
    }
}
