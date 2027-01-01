package com.daquv.quvi.service.user;

import com.daquv.quvi.service.universe.UniverseService;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.auth.RoleGrantDto;
import com.daquv.quvi.dto.auth.UserResponseDto;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.UserRoleSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.context.SecurityContextHolder;

import static com.daquv.quvi.fixture.TestConstants.*;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

/**
 * Purpose: invariant — `UserService.listUsers` 의 가시성 분기: <b>admin 은 자기 Universe 를 쓰는
 *          사용자만 보고, master 는 전부 본다.</b> 가르는 축이 사람의 소속(domain)이 아니라 그가 쓰는
 *          Universe 라, 같은 회사라도 다른 Universe 를 쓰면 서로 안 보인다.
 *            - master → `findAllLive`
 *            - 그 외 (admin) → `findLiveByUniverseId(자기 Universe)`, Universe 가 없으면 빈 목록
 *          신규 role 추가 시 이 분기가 누락되면 cross-universe 누출.
 *
 *          Purpose: refactor-safety — `AuthContext.getCurrentUser() == null` 가드 → NOT_AUTHENTICATED,
 *          `UserResponseDto` 의 Universe 표시(Universe 없는 사용자는 빈칸).
 *
 * Rule: AR-A6
 */
@ExtendWith(MockitoExtension.class)
public class UserServiceTest {

    @Mock
    private UserRepository quviUserRepository;

    @Mock
    private SettingService settingService;

    @Mock
    private UniverseService universeService;

    @Mock
    private UserRoleService userRoleService;

    @InjectMocks
    private UserService quviUserService;

    private static final Long ADMIN_UNIVERSE_ID = 7L;

    private User masterUser;
    private User adminUser;

    @BeforeEach
    public void setUp() {
        masterUser = User.builder()
                .userId("masteruser").userPwd(USER_PASSWORD).userNm("Master User").build();
        adminUser = UserFixtures.createSeparateAdminUser();
    }

    @AfterEach
    public void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    public void testListUsers_MasterRole_ReturnsAllUsers() {
        // Given
        UserFixtures.setAuthentication(masterUser, UserFixtures.DEPLOYMENT_ADMIN_ROLES);
        User user2 = User.builder()
                .userId("user2").userPwd("pw").userNm("User Two").build();
        when(quviUserRepository.findAllLive()).thenReturn(List.of(masterUser, user2));

        // When
        List<UserResponseDto> result = quviUserService.listUsers();

        // Then
        assertThat(result).hasSize(2);
        verify(quviUserRepository).findAllLive();
        verify(quviUserRepository, never()).findLiveByUniverseId(anyLong());
    }

    @Test
    public void testListUsers_AdminRole_ReturnsSameUniverseUsersOnly() {
        // Given
        UserFixtures.setAuthentication(adminUser, UserFixtures.OPERATOR_ROLES);
        User sameUniverseUser = User.builder()
                .userId("sameuser").userPwd("pw").userNm("Same Universe").build();
        when(settingService.universeIdOf(adminUser.getUserId())).thenReturn(ADMIN_UNIVERSE_ID);
        when(quviUserRepository.findLiveByUniverseId(ADMIN_UNIVERSE_ID))
                .thenReturn(List.of(adminUser, sameUniverseUser));

        // When
        List<UserResponseDto> result = quviUserService.listUsers();

        // Then: domain 이 달라도 같은 Universe 면 보인다 — 축이 사람이 아니라 데이터다
        assertThat(result).hasSize(2);
        verify(quviUserRepository).findLiveByUniverseId(ADMIN_UNIVERSE_ID);
        verify(quviUserRepository, never()).findAllLive();
    }

    /** 배포 기본 범위의 admin 은 배정이 빈 계정도 본다 — 그 계정들은 그 범위에 선다. */
    @Test
    public void testListUsers_DefaultUniverseAdmin_SeesUnassignedUsers() {
        UserFixtures.setAuthentication(adminUser, UserFixtures.OPERATOR_ROLES);
        User unassigned = User.builder().userId("floater").userPwd("pw").userNm("Unassigned").build();
        when(settingService.universeIdOf(adminUser.getUserId())).thenReturn(ADMIN_UNIVERSE_ID);
        when(settingService.deploymentDefaultUniverseId()).thenReturn(ADMIN_UNIVERSE_ID);
        when(quviUserRepository.findLiveByUniverseId(ADMIN_UNIVERSE_ID)).thenReturn(List.of(adminUser));
        when(quviUserRepository.findLiveUnassigned()).thenReturn(List.of(unassigned));

        List<UserResponseDto> result = quviUserService.listUsers();

        assertThat(result).extracting(UserResponseDto::getUserId).containsExactlyInAnyOrder(
                adminUser.getUserId(), "floater");
    }

    /** Universe 를 안 받은 admin 은 아무도 못 본다 — 못 정한 범위를 "전부"로 넓히지 않는다. */
    @Test
    public void testListUsers_AdminWithoutUniverse_ReturnsEmpty() {
        // Given
        UserFixtures.setAuthentication(adminUser, UserFixtures.OPERATOR_ROLES);
        when(settingService.universeIdOf(adminUser.getUserId())).thenReturn(null);

        // When
        List<UserResponseDto> result = quviUserService.listUsers();

        // Then
        assertThat(result).isEmpty();
        verify(quviUserRepository, never()).findAllLive();
        verify(quviUserRepository, never()).findLiveByUniverseId(anyLong());
    }

    @Test
    public void testListUsers_ResponseContainsUserFields() {
        // Given
        UserFixtures.setAuthentication(masterUser, UserFixtures.DEPLOYMENT_ADMIN_ROLES);
        masterUser.assignUniverse(3L);
        when(quviUserRepository.findAllLive()).thenReturn(List.of(masterUser));
        when(settingService.effectiveUniverseId(3L)).thenReturn(3L);
        when(universeService.namesOf(List.of(3L))).thenReturn(Map.of(3L, "마스터 Universe"));
        when(userRoleService.grantsOf(List.of(masterUser))).thenReturn(Map.of("masteruser",
                List.of(new RoleGrantDto(QuviRole.SYSTEM_ADMIN, UserRoleSource.DIRECT, "system", null))));

        // When
        List<UserResponseDto> result = quviUserService.listUsers();

        // Then
        UserResponseDto dto = result.get(0);
        assertThat(dto.getUserId()).isEqualTo("masteruser");
        assertThat(dto.getUserNm()).isEqualTo("Master User");
        assertThat(dto.getRoles()).extracting(RoleGrantDto::role).containsExactly(QuviRole.SYSTEM_ADMIN);
        assertThat(dto.getUniverseName()).isEqualTo("마스터 Universe");
    }

    @Test
    public void testListUsers_UserWithoutUniverse_ShowsBlankUniverse() {
        // Given — 아직 Universe 를 안 고른 사용자. 목록에서 빠지지는 않는다(자기 Universe 가 없을 뿐).
        UserFixtures.setAuthentication(masterUser, UserFixtures.DEPLOYMENT_ADMIN_ROLES);
        User scopeless = User.builder()
                .userId("scopeless").userPwd("pw").userNm("No Universe").build();
        when(quviUserRepository.findAllLive()).thenReturn(List.of(scopeless));
        when(settingService.effectiveUniverseId((Long) null)).thenReturn(null);

        // When
        List<UserResponseDto> result = quviUserService.listUsers();

        // Then
        assertThat(result).hasSize(1);
        assertThat(result.get(0).getUniverseId()).isNull();
        assertThat(result.get(0).getUniverseName()).isNull();
    }

    @Test
    public void testListUsers_NotAuthenticated_ThrowsBusinessException() {
        // Given: SecurityContext에 인증 정보 없음
        SecurityContextHolder.clearContext();

        // When / Then
        assertThatThrownBy(() -> quviUserService.listUsers())
                .isInstanceOf(BusinessException.class);
    }

    @Test
    public void testListUsers_EmptyUserList_ReturnsEmptyList() {
        // Given
        UserFixtures.setAuthentication(masterUser, UserFixtures.DEPLOYMENT_ADMIN_ROLES);
        when(quviUserRepository.findAllLive()).thenReturn(List.of());

        // When
        List<UserResponseDto> result = quviUserService.listUsers();

        // Then
        assertThat(result).isEmpty();
    }

}
