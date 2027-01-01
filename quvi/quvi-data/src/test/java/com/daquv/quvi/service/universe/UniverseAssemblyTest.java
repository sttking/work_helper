package com.daquv.quvi.service.universe;


import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.sl.SlVersionService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import com.daquv.quvi.config.bootstrap.SeedLoader;
import com.daquv.quvi.service.SettingService;
import org.mockito.Mock;
import org.springframework.beans.factory.ObjectProvider;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Universe 는 조립으로만 태어나고, 조립은 Universe → binding → active main 을 이
 * 순서로 한 트랜잭션에서 세운다. main 이 자기 anchor 를 binding 에서 읽으므로 순서 자체가 계약이다.
 *
 * <p>그리고 비활성 DbSource 를 든 Universe 에는 사람을 세울 수 없다 — 세우는 순간부터 질의가 그 소스로 가는데
 * 그 소스는 질의를 처리하지 않는다. 소스가 여럿이면 전부 살아 있어야 한다(하나만 죽어도 그 소스를 짚는
 * 문장만 실패하는데, 그 실패는 질의 도중에야 보인다). 가리키는 DbSource 행이 없는 binding 도 같다 — 통과시키면
 * 첫 질의에서야 죽는다.
 *
 * Rule: DB-I6, SV-I7, UNI-C1, UNI-C3, UNI-I1
 */
@ExtendWith(MockitoExtension.class)
class UniverseAssemblyTest {

    private static final long UNIVERSE = 11L;

    @Mock private UniverseRepository universeRepository;
    @Mock private UniverseService universeService;
    @Mock private SlVersionService slVersionService;
    @Mock private SettingService settingService;
    @Mock private DbSourceRepository dbConnectionRepository;

    @Mock private ObjectProvider<SeedLoader> seedLoader;
    @Mock private UniverseScopeGuard scopeGuard;
    @Mock
    private CheckpointVersionService versions;

    @Mock
    private UniverseSourceRepository universeSourceRepository;

    @Mock
    private UserRepository userRepository;

    @Mock private EntityManager entityManager;

    @InjectMocks private UniverseCrudService universeCrudService;

    @Test
    void create_bindsSourcesThenOpensActiveMain() {
        when(universeRepository.save(any(Universe.class))).thenAnswer(inv -> universe());
        when(dbConnectionRepository.findById(3L)).thenReturn(Optional.of(
                DbSource.builder().databaseName("sales").schemaName("public").build()));
        universeCrudService.create("Sales", List.of(3L));

        InOrder order = inOrder(universeRepository, universeService, slVersionService);
        order.verify(universeRepository).save(any(Universe.class));
        order.verify(universeService).bindDbSource(UNIVERSE, 3L);
        order.verify(slVersionService).createVersionForUniverse(UNIVERSE, "Initial version");
    }

    /**
     * 소스를 여럿 묶는 것이 조립의 요점이다 — 그 Universe 의 문장들은 참조 model 이 지목한 소스로 각각
     * 나간다. 순서는 하나짜리와 같다(Universe → binding → active main).
     */
    @Test
    void create_bindsEveryChosenDbSource() {
        when(universeRepository.save(any(Universe.class))).thenAnswer(inv -> universe());
        when(dbConnectionRepository.findById(3L)).thenReturn(Optional.of(
                DbSource.builder().databaseName("sales").schemaName("public").build()));
        when(dbConnectionRepository.findById(4L)).thenReturn(Optional.of(
                DbSource.builder().databaseName("ops").schemaName("public").build()));

        universeCrudService.create("Both", List.of(3L, 4L));

        InOrder order = inOrder(universeRepository, universeService, slVersionService);
        order.verify(universeRepository).save(any(Universe.class));
        order.verify(universeService).bindDbSource(UNIVERSE, 3L);
        order.verify(universeService).bindDbSource(UNIVERSE, 4L);
        order.verify(slVersionService).createVersionForUniverse(UNIVERSE, "Initial version");
    }

    /** DB 소스가 0 개면 질의가 갈 곳이 없다 — Universe 가 아니다. */
    @Test
    void create_rejectsAWorldWithNoDbSource() {
        assertThatThrownBy(() -> universeCrudService.create("None", List.of()))
                .isInstanceOf(BusinessException.class);
        verify(universeRepository, never()).save(any(Universe.class));
    }

    @Test
    void create_rejectsBlankName() {
        assertThatThrownBy(() -> universeCrudService.create("  ", List.of(3L)))
                .isInstanceOf(BusinessException.class);
        verify(universeRepository, never()).save(any(Universe.class));
    }

    /**
     * 조립은 System Admin 전용이고, 그 판정이 컨트롤러가 아니라 이 서비스에 산다 — 채널이
     * 셋(HTTP·TUI·계정 생성)이라 채널마다 재면 다음 채널 하나가 조용히 빠진다.
     */
    @Test
    void assemblyIsSystemAdminOnly() {
        doThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED))
                .when(scopeGuard).requireSystemAdmin();

        assertThatThrownBy(() -> universeCrudService.create("Sales", List.of(3L)))
                .isInstanceOf(BusinessException.class);
        verify(universeRepository, never()).save(any(Universe.class));
    }

    /**
     * 잠그는 주장: <b>배정의 게이트는 등급이 아니라 "이 범위로 사람을 세울 수 있는가" 이고, 그것을
     * 조립의 게이트와 같은 것으로 되돌리면 안 된다.</b> master 는 어느 범위로든, 그 범위에 선
     * 운영자는 자기 범위로만 세운다 — 조립의 master 게이트로 되돌리면 두 단계가 한 단계로 눌리고,
     * 그 회귀는 admin 이 자기 범위에도 사람을 못 세우는 403 으로만 보인다.
     */
    @Test
    void assignmentIsGatedByTheTargetScopeNotByGrade() {
        doThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED))
                .when(scopeGuard).requireAssigner(UNIVERSE, "u1");

        assertThatThrownBy(() -> universeCrudService.assign("u1", UNIVERSE))
                .isInstanceOf(BusinessException.class);
        verify(settingService, never()).assignUniverse(anyString(), anyLong());
        verify(scopeGuard, never()).requireSystemAdmin();
    }

    /**
     * 해체 중인 범위에 사람을 세우면 그 사람은 곧 사라질 자리에 선다. master 라고 예외가 아니다 —
     * DELETING 은 등급이 아니라 상태가 거는 문이다.
     */
    @Test
    void assign_rejectsAUniverseBeingTornDown() {
        Universe dying = universe();
        dying.markDeleting();
        when(universeRepository.findById(UNIVERSE)).thenReturn(Optional.of(dying));

        assertThatThrownBy(() -> universeCrudService.assign("u1", UNIVERSE))
                .isInstanceOf(BusinessException.class);
        verify(settingService, never()).assignUniverse(anyString(), anyLong());
    }

    @Test
    void assign_writesTheUniverseOntoTheUsersSetting() {
        when(universeRepository.findById(UNIVERSE)).thenReturn(Optional.of(universe()));
        when(universeService.dbSourceIdsOf(UNIVERSE)).thenReturn(List.of());

        universeCrudService.assign("u1", UNIVERSE);

        verify(settingService).assignUniverse("u1", UNIVERSE);
    }

    @Test
    void assign_rejectsAUniverseHoldingAnInactiveSource() {
        DbSource dead = DbSource.builder().id(7L).status(DbSource.STATUS_DEACTIVE).build();
        when(universeRepository.findById(UNIVERSE)).thenReturn(Optional.of(universe()));
        when(universeService.dbSourceIdsOf(UNIVERSE)).thenReturn(List.of(7L));
        when(dbConnectionRepository.findById(7L)).thenReturn(Optional.of(dead));

        assertThatThrownBy(() -> universeCrudService.assign("u1", UNIVERSE))
                .isInstanceOf(BusinessException.class);
        verify(settingService, never()).assignUniverse(anyString(), anyLong());
    }

    @Test
    void assign_rejectsAUniverseWhereOnlyOneOfSeveralSourcesIsDead() {
        DbSource live = DbSource.builder().id(7L).status(DbSource.STATUS_ACTIVE).build();
        DbSource dead = DbSource.builder().id(8L).status(DbSource.STATUS_DEACTIVE).build();
        when(universeRepository.findById(UNIVERSE)).thenReturn(Optional.of(universe()));
        when(universeService.dbSourceIdsOf(UNIVERSE)).thenReturn(List.of(7L, 8L));
        when(dbConnectionRepository.findById(7L)).thenReturn(Optional.of(live));
        when(dbConnectionRepository.findById(8L)).thenReturn(Optional.of(dead));

        assertThatThrownBy(() -> universeCrudService.assign("u1", UNIVERSE))
                .isInstanceOf(BusinessException.class);
        verify(settingService, never()).assignUniverse(anyString(), anyLong());
    }

    @Test
    void assign_rejectsAUniverseBindingASourceThatNoLongerExists() {
        when(universeRepository.findById(UNIVERSE)).thenReturn(Optional.of(universe()));
        when(universeService.dbSourceIdsOf(UNIVERSE)).thenReturn(List.of(7L));
        when(dbConnectionRepository.findById(7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> universeCrudService.assign("u1", UNIVERSE))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_FOUND);
                    assertThat(e.getMessage()).contains("7");
                });
        verify(settingService, never()).assignUniverse(anyString(), anyLong());
    }

    private static Universe universe() {
        Universe u = Universe.builder().name("Sales").build();
        ReflectionTestUtils.setField(u, "universeId", UNIVERSE);
        return u;
    }
}
