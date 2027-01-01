package com.daquv.quvi.service.universe;


import com.daquv.quvi.config.bootstrap.SeedLoader;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.SettingService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.function.Consumer;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 설 자리가 <b>한 번도</b> 없었던 사용자는 자기 첫 범위를 스스로 세울 수 있고,
 *          이미 선 사람은 못 세운다. 범위를 <b>옮기는</b> 일은 여전히 master 만 한다.
 *
 *          함께 잠그는 것 하나 더: 그 판정은 <b>기본 범위까지 메운 실효 범위</b>로 한다. 배포가
 *          기본 범위를 정했다는 것이 "이 배포에서 배정 공백은 정상 상태다" 라는 선언이므로, 그
 *          배포에서 아무도 첫 조립을 못 하는 것이 맞다.
 *
 * Rule: CTX-C7, CTX-I8, UNI-C2, UNI-I13
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UniverseFirstAssemblyTest {

    private static final String USER = "newbie";
    private static final Long CONNECTION_ID = 42L;
    private static final Long NEW_UNIVERSE_ID = 900L;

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

    private void repositoryAcceptsAssembly() {
        when(dbConnectionRepository.findById(CONNECTION_ID))
                .thenReturn(Optional.of(DbSource.builder().id(CONNECTION_ID).build()));
        when(universeRepository.save(any(Universe.class)))
                .thenAnswer(invocation -> withGeneratedId(invocation.getArgument(0)));
        LayerVersion initial = LayerVersion.builder().build();
        when(slVersionService.createVersionForUniverse(anyLong(), anyString())).thenReturn(initial);
    }

    /**
     * 식별자는 저장 시점에 시퀀스가 발급한다 — 조립은 그 값을 읽어 binding·배정에 쓰므로, 안 채우면
     * 저장 다음 줄부터 전부 null 로 돈다. 세터가 없는 것은 의도이므로(설정 엔티티는 불변 패턴)
     * 여기서만 리플렉션으로 흉내낸다.
     */
    private static Universe withGeneratedId(Universe universe) {
        try {
            var field = Universe.class.getDeclaredField("universeId");
            field.setAccessible(true);
            field.set(universe, NEW_UNIVERSE_ID);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Universe.universeId 필드가 사라졌다 — 테스트를 고칠 것", e);
        }
        return universe;
    }

    @Test
    void neverAssignedUserAssemblesAndIsSeatedInOneGo() {
        when(settingService.universeIdOf(USER)).thenReturn(null);
        repositoryAcceptsAssembly();

        universeCrudService.createForFirstUser(USER, "영업 데이터", List.of(CONNECTION_ID));

        verify(universeService).bindDbSource(NEW_UNIVERSE_ID, CONNECTION_ID);
        verify(settingService).assignUniverse(USER, NEW_UNIVERSE_ID);
        // 첫 조립은 System Admin 을 요구하지 않는다 — 요구하면 정확히 대상 사용자만 못 쓴다.
        verify(scopeGuard, never()).requireSystemAdmin();
    }

    @Test
    void alreadySeatedUserCannotAssembleAgain() {
        when(settingService.universeIdOf(USER)).thenReturn(7L);

        assertThatThrownBy(() -> universeCrudService.createForFirstUser(USER, "다른 데이터", List.of(CONNECTION_ID)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("이미 Universe 에 속해 있습니다");

        verify(universeRepository, never()).save(any());
        verify(settingService, never()).assignUniverse(anyString(), anyLong());
    }

    /**
     * 배포 기본 범위에 서 있는 사람은 설 자리가 있는 사람이다 — 배정 컬럼이 비었다는 이유로
     * 자기 범위를 새로 세우면, 그 배포의 사용자 전원이 운영자가 세워 둔 범위를 두고 각자 자기
     * 범위를 만들어 나간다. 이 흐름을 닫는 web 토글이 없어진 뒤로 이 자리가 그 판정을 혼자 진다.
     */
    @Test
    void standingOnTheDeploymentDefaultCountsAsAlreadySeated() {
        when(settingService.assignedUniverseIdOf(USER)).thenReturn(null);
        when(settingService.universeIdOf(USER)).thenReturn(1L);   // 기본 범위에 서 있다

        assertThatThrownBy(() -> universeCrudService.createForFirstUser(USER, "내 데이터", List.of(CONNECTION_ID)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("이미 Universe 에 속해 있습니다");

        verify(universeRepository, never()).save(any());
        verify(settingService, never()).assignUniverse(anyString(), anyLong());
    }

    /**
     * 첫 조립은 표준 context 를 채운다 — 이 경로에는 프롬프트를 대신 넣어 줄 운영자가 없다. 안 채우면 그 사용자의
     * 첫 질문이 "프롬프트가 설정되지 않았습니다: sql_agent" 로 죽는데, 스스로 고칠 표면도 없다(2026-08-27).
     */
    @Test
    void firstAssemblySeedsContext() {
        when(settingService.universeIdOf(USER)).thenReturn(null);
        repositoryAcceptsAssembly();
        SeedLoader loader = mock(SeedLoader.class);
        doAnswer(invocation -> {
            invocation.getArgument(0, Consumer.class).accept(loader);
            return null;
        }).when(seedLoader).ifAvailable(any());

        universeCrudService.createForFirstUser(USER, "영업 데이터", List.of(CONNECTION_ID));

        verify(loader).seedInto(any());
    }

    @Test
    void assemblyStillNeedsAtLeastOneDbSource() {
        when(settingService.universeIdOf(USER)).thenReturn(null);

        assertThatThrownBy(() -> universeCrudService.createForFirstUser(USER, "빈 데이터", List.of()))
                .isInstanceOf(BusinessException.class);

        verify(settingService, never()).assignUniverse(anyString(), anyLong());
    }
}
