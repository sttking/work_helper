package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.CodeAutoValue;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.ColumnProfile;
import com.daquv.quvi.entity.ColumnProfileValue;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.repository.ColumnProfileRepository;
import com.daquv.quvi.repository.ColumnProfileValueRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.columnprofile.ColumnProfileStore;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Location;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 해체 표시가 선 Universe 에는 이미 돌던 수집도 아무것도 쓰지 않는다: 다음 Code Mapping 의 수집 행을 만들지
 * 않고, 고객 DB 를 읽는 사이 표시가 서면 읽은 값·상태·기록을 담지 않으며, Column Profile 도 만들거나 바꾸지 않는다. 표시보다 먼저
 * 쓰기 시작한 수집은 표시를 기다리게 해, 뒤이은 해체 단계가 그 행을 본다. 그 잠금이 같은 수집 한 벌의 겹친 쓰기를 교착시키지 않는다.
 *
 * <p>쓰기가 각자 커밋하고 표시가 그 사이에 끼어든다 — 테스트-관리 트랜잭션을 끄고, 만든 행은 끝나면 지운다.
 *
 * Rule: UNI-I12
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class CollectionDuringDissolutionTest extends BaseIntegrationTest {

    private static final Long MAIN_VERSION_ID = 70L;
    private static final Location LOCATION = Location.of(7L, null, "sales", "orders", "status");
    private static final DbSource CONNECTION = DbSource.builder().id(10L).dbType(DbType.POSTGRESQL).build();
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 10, 16, 3, 0, 30);

    @Autowired private UniverseRepository universeRepository;
    @Autowired private UniverseService universeService;
    @Autowired private CodeCollectionRepository collectionRepository;
    @Autowired private CodeAutoValueRepository autoValueRepository;
    @Autowired private CodeValueRepository codeValueRepository;
    @Autowired private CodeMappingStatusService statusService;
    @Autowired private CodeCollectionLog collectionLog;
    @Autowired private CodeAutoValueStore autoValueStore;
    @Autowired private ColumnProfileStore profileStore;
    @Autowired private ColumnProfileRepository profileRepository;
    @Autowired private ColumnProfileValueRepository profileValueRepository;
    @Autowired private TransactionTemplate transaction;

    private final CodeMappingRepository mappings = mock(CodeMappingRepository.class);
    private final SqlExecutor sqlExecutor = mock(SqlExecutor.class);

    private Long universeId;

    @BeforeEach
    void setUp() {
        universeId = universeRepository.save(Universe.builder().name("dissolve-collect").build()).getUniverseId();
    }

    @AfterEach
    void clean() {
        autoValueStore.deleteUniverse(universeId);
        profileRepository.findByUniverseId(universeId).forEach(p -> profileStore.drop(p.getId()));
        universeRepository.deleteById(universeId);
    }

    @Test
    void aRoundWhoseUniverseIsMarkedMidway_makesNoRecordForTheNextCodeMapping() {
        CodeMapping first = mapping(1L, "A");
        CodeMapping second = mapping(2L, "B");
        when(mappings.findByVersionIdOrderByColumnHint(MAIN_VERSION_ID)).thenReturn(List.of(first, second));
        LayerVersion main = LayerVersion.builder().universeId(universeId).build();
        ReflectionTestUtils.setField(main, "versionId", MAIN_VERSION_ID);
        SlVersionService versions = mock(SlVersionService.class);
        when(versions.findMainVersionForUniverse(universeId)).thenReturn(Optional.of(main));
        CodeMappingCollectionService collecting = mock(CodeMappingCollectionService.class);
        when(collecting.collect(1L, null)).thenAnswer(inv -> {
            mark();
            return null;
        });

        new CodeMappingAutoCollector(universeRepository, versions, mappings, collectionRepository, statusService,
                collecting).runTick(NOW);

        assertThat(collectionRepository.findByUniverseId(universeId)).hasSize(1)
                .allMatch(c -> c.getQueryFingerprint().equals(CodeAutoValueStore.fingerprintOf(first)));
    }

    @Test
    void aCollectionWhoseUniverseIsMarkedWhileItReads_keepsNothingItRead() {
        CodeMapping mapping = mapping(1L, "A");
        when(mappings.findById(1L)).thenReturn(Optional.of(mapping));
        Long collectionId = statusService.ensureCollection(universeId, CodeAutoValueStore.fingerprintOf(mapping));
        autoValueRepository.save(CodeAutoValue.builder().collectionId(collectionId).name("old").codeValue("O").build());
        when(sqlExecutor.execute(any(), any(DbSource.class), any(), any(), any())).thenAnswer(inv -> {
            mark();
            return new SqlResult(List.of(new ColumnHeader("name", ColumnType.VARCHAR),
                    new ColumnHeader("code_value", ColumnType.VARCHAR)),
                    new ArrayList<>(List.<Object[]>of(new Object[]{"new", "N"})), false);
        });

        assertThatThrownBy(() -> collectionService().collect(1L, null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("해체 중");

        assertThat(autoValueRepository.findByCollectionIdIn(List.of(collectionId)))
                .extracting(CodeAutoValue::getName).containsExactly("old");
        assertThat(collectionRepository.findById(collectionId).orElseThrow().getLastCollectionStatus()).isNull();
        assertThat(collectionLog.read(collectionId)).isEmpty();
    }

    @Test
    void aColumnProfileIsNeitherMadeNorChangedAfterTheMark() {
        ColumnProfile made = profileStore.ensure(universeId, LOCATION, "operator1");
        profileStore.recordSuccess(made.getId(), measured("OLD"));
        mark();

        assertThatThrownBy(() -> profileStore.recordSuccess(made.getId(), measured("NEW")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("해체 중");
        assertThatThrownBy(() -> profileStore.ensure(universeId, LOCATION, "operator2"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("해체 중");

        assertThat(profileRepository.findByUniverseId(universeId)).hasSize(1);
        assertThat(profileValueRepository.findByProfileId(made.getId()))
                .extracting(ColumnProfileValue::getItemValue).containsExactly("OLD");
    }

    @Test
    void theMarkWaitsForAWriteThatPassedTheCheck() throws Exception {
        CountDownLatch passed = new CountDownLatch(1);
        AtomicBoolean writeCommitting = new AtomicBoolean();
        Thread writer = new Thread(() -> transaction.executeWithoutResult(status -> {
            universeService.requireNotDissolving(universeId);
            passed.countDown();
            // 표시가 이 커밋 전에 잠금까지 가도록 붙잡아 둔다 — 시험 DB 의 잠금 대기 한도(LOCK_TIMEOUT)보다 짧게.
            sleep(500);
            writeCommitting.set(true);
        }));
        writer.start();
        assertThat(passed.await(5, TimeUnit.SECONDS)).isTrue();

        Boolean markedAfterTheWrite = transaction.execute(status -> {
            universeRepository.lockAllForDissolutionMark();
            return writeCommitting.get();
        });
        writer.join(10_000);

        assertThat(markedAfterTheWrite).isTrue();
    }

    @Test
    void aStatusWriteThatOverlapsAReplaceOfTheSameCollection_waitsInsteadOfDeadlocking() throws Exception {
        Long collectionId = statusService.ensureCollection(universeId, "overlap");
        CountDownLatch collectionLocked = new CountDownLatch(1);
        // 값 교체의 잠금 순서 그대로다 — 수집 행을 쥔 채 쓰고, 마지막에 Universe 행을 잠근다.
        CompletableFuture<Void> replace = CompletableFuture.runAsync(() -> transaction.executeWithoutResult(status -> {
            collectionRepository.lockById(collectionId);
            collectionLocked.countDown();
            // 상태 쓰기가 제 첫 잠금까지 가도록 붙잡아 둔다 — 시험 DB 의 잠금 대기 한도(LOCK_TIMEOUT)보다 짧게.
            sleep(500);
            universeService.requireNotDissolving(universeId);
        }));
        assertThat(collectionLocked.await(5, TimeUnit.SECONDS)).isTrue();

        statusService.updateCollectionStatus(collectionId, CodeMappingStatusService.SUCCESS, "ok");
        replace.get(10, TimeUnit.SECONDS);

        assertThat(collectionRepository.findById(collectionId).orElseThrow().getLastCollectionStatus())
                .isEqualTo(CodeMappingStatusService.SUCCESS);
    }

    private void mark() {
        transaction.executeWithoutResult(status -> universeRepository.lockAllForDissolutionMark().stream()
                .filter(u -> u.getUniverseId().equals(universeId)).forEach(Universe::markDeleting));
    }

    private CodeMapping mapping(Long id, String hint) {
        CodeMapping mapping = CodeMapping.builder().columnHint(hint)
                .collectionQuery("SELECT name, code_value FROM dict_" + hint).schedule("0 0 3 * * *")
                .collectionOperatorUserId("op").universeId(universeId).versionId(MAIN_VERSION_ID).build();
        ReflectionTestUtils.setField(mapping, "id", id);
        return mapping;
    }

    // 고객 DB 에 닿는 부분만 갈음한다 — 쓰기와 해체 판정은 실제 행 위에서 돈다.
    private CodeMappingCollectionService collectionService() {
        StatementSourcePlanner planner = mock(StatementSourcePlanner.class);
        when(planner.plan(anyString(), any(), any(), any())).thenReturn(new StatementSourcePlanner.Single(CONNECTION));
        PhysicalSqlGateway gateway = mock(PhysicalSqlGateway.class);
        when(gateway.unshaped(anyString(), any(), anyString(), anyString()))
                .thenAnswer(inv -> ExecutableSqlFixtures.of(inv.getArgument(0)));
        return new CodeMappingCollectionService(mappings, codeValueRepository, autoValueRepository, statusService,
                sqlExecutor, gateway, mock(DesignatedOperator.class), mock(ApplicationEventPublisher.class), planner,
                mock(FederationSqlRunner.class), collectionLog, collectionRepository, mock(AccessShapingService.class),
                universeService, transaction);
    }

    private static ColumnProfileStore.Measured measured(String value) {
        return new ColumnProfileStore.Measured(1L, 0L, List.<Object[]>of(new Object[]{value, 1L}), false);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
