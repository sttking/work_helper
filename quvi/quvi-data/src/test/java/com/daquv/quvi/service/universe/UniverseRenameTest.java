package com.daquv.quvi.service.universe;


import com.daquv.quvi.config.bootstrap.SeedLoader;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.SettingService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.EnumSet;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Universe 이름은 <b>사람이 붙이는 라벨</b>이다. 부트스트랩이 지어주는 이름은
 * 초기값일 뿐이고 운영자가 바꾼다. 바꿔도 anchor(universeId)와 소스 집합은 그대로다. 빈 이름은
 * 거부한다 — 이름이 없으면 그 Universe 를 화면·알림에서 가리킬 수 없다.
 *
 * <p>누가 고치나: Universe Admin 은 자기가 선 범위만, System Admin 은 어느 범위든 고친다 — 이름은 범위
 * 자체의 것이라 범위 자체를 다루는 사람의 일이다. 그 밖의 사람은 자기가 선 범위라도 못 고친다. 그 판정이 컨트롤러가
 * 아니라 서비스 층에 있는 이유는 채널이 늘어도 다시 세우지 않게 하기 위해서다.
 *
 * Rule: UNI-I1, UNI-I2
 */
@ExtendWith(MockitoExtension.class)
class UniverseRenameTest {

    @Mock private UniverseRepository universeRepository;
    @Mock private UniverseSourceRepository universeSourceRepository;
    @Mock private UniverseService universeService;
    @Mock private SlVersionService slVersionService;
    @Mock private SettingService settingService;
    @Mock private DbSourceRepository dbConnectionRepository;
    @Mock private ObjectProvider<SeedLoader> seedLoader;
    @Mock private UniverseScopeGuard scopeGuard;

    @Mock
    private CheckpointVersionService versions;

    @Mock
    private UserRepository userRepository;

    @InjectMocks private UniverseCrudService universeCrudService;

    @AfterEach
    void clearSignIn() {
        SecurityContextHolder.clearContext();
    }

    private static void signInAs(QuviRole role) {
        QuviUserDetails details = new QuviUserDetails(UserFixtures.createAdminUser(), EnumSet.of(role));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    @Test
    void rename_keepsTheAnchorAndReplacesOnlyTheLabel() {
        signInAs(QuviRole.UNIVERSE_ADMIN);
        Universe universe = Universe.builder().name("Sales DB").build();
        when(universeRepository.findById(7L)).thenReturn(Optional.of(universe));
        when(universeRepository.save(any(Universe.class))).thenAnswer(inv -> inv.getArgument(0));

        Universe renamed = universeCrudService.rename(7L, "  영업 데이터  ");

        assertThat(renamed.getName()).isEqualTo("영업 데이터");
    }

    /**
     * System Admin 이 아니면 남의 범위 이름은 못 고친다. 게이트가 <b>먼저</b> 걸려서 조회조차 하지
     * 않는 것이 요점이다: 이름을 읽고 나서 거절하면 그 이름은 이미 호출자에게 새어 나갈 수 있다.
     */
    @Test
    void rename_isGatedByRangeNotByGrade() {
        signInAs(QuviRole.UNIVERSE_ADMIN);
        doThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED))
                .when(scopeGuard).requireUniverse(7L);

        assertThatThrownBy(() -> universeCrudService.rename(7L, "새 이름"))
                .isInstanceOf(BusinessException.class);
        verify(universeRepository, never()).findById(any());
        verify(universeRepository, never()).save(any());
    }

    /**
     * 자기가 선 범위라도 Universe Admin 이 아니면 못 고친다 — 범위 판정만으로는 역할 없는 사람이 설치 흐름의 좌표
     * 수정 길로 들어와 자기 범위 이름을 바꿀 수 있었다.
     */
    @Test
    void callerWithoutUniverseAdmin_cannotRenameEvenTheirOwnUniverse() {
        signInAs(QuviRole.SL_EDITOR);

        assertThatThrownBy(() -> universeCrudService.rename(7L, "새 이름"))
                .isInstanceOf(BusinessException.class);
        verify(universeRepository, never()).save(any());
    }

    @Test
    void callerWithNoRole_cannotRenameEvenTheirOwnUniverse() {
        QuviUserDetails details = new QuviUserDetails(UserFixtures.createAdminUser(), EnumSet.noneOf(QuviRole.class));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));

        assertThatThrownBy(() -> universeCrudService.rename(7L, "새 이름"))
                .isInstanceOf(BusinessException.class);
        verify(universeRepository, never()).save(any());
    }

    @Test
    void systemAdmin_renamesAnyUniverse() {
        signInAs(QuviRole.SYSTEM_ADMIN);
        when(universeRepository.findById(7L)).thenReturn(Optional.of(Universe.builder().name("Sales DB").build()));
        when(universeRepository.save(any(Universe.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThat(universeCrudService.rename(7L, "영업 데이터").getName()).isEqualTo("영업 데이터");
        verify(scopeGuard, never()).requireUniverse(any());
    }

    @Test
    void rename_rejectsBlankName() {
        signInAs(QuviRole.UNIVERSE_ADMIN);
        when(universeRepository.findById(7L))
                .thenReturn(Optional.of(Universe.builder().name("Sales DB").build()));

        assertThatThrownBy(() -> universeCrudService.rename(7L, "   "))
                .isInstanceOf(IllegalArgumentException.class);
        verify(universeRepository, never()).save(any());
    }

    @Test
    void rename_unknownUniverse_throwsNotFound() {
        signInAs(QuviRole.UNIVERSE_ADMIN);
        when(universeRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> universeCrudService.rename(99L, "새 이름"))
                .isInstanceOf(BusinessException.class);
    }

    /**
     * 표시 자리는 없는 id 에 대해 던지지 않는다 — 지워진 Universe 를 가리키는 옛 행이 있을 수 있다.
     * 쓰기(rename)와 정반대 방향의 계약이라 같은 파일에 둔다.
     */
    @Test
    void nameOf_unknownUniverse_returnsNull() {
        UniverseService realService = new UniverseService(
                universeRepository, universeSourceRepository, dbConnectionRepository);
        when(universeRepository.findById(99L)).thenReturn(Optional.empty());

        assertThat(realService.nameOf(99L)).isNull();
        assertThat(realService.nameOf(null)).isNull();
    }
}
