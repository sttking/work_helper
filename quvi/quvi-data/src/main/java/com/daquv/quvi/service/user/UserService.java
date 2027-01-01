package com.daquv.quvi.service.user;

import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseService;

import com.daquv.quvi.dto.auth.AccountState;
import com.daquv.quvi.dto.auth.RoleGrantDto;
import com.daquv.quvi.dto.auth.UiProbeAccountDto;
import com.daquv.quvi.dto.auth.UserResponseDto;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.i18n.UiLanguage;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.config.security.AuthContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 계정의 읽기와 본인의 화면 언어·밝기. 계정·역할·Signup Code 를 만들고 바꾸는 것은 quring 이다. */
@Service
@RequiredArgsConstructor
public class UserService {

    // web_quvi 의 UiTheme 과 같은 집합이다. chat 사용자 설정에 있던 시절의 값 그대로라 옮겨 온 값도 이 둘이다.
    public static final List<String> UI_THEMES = List.of("WHITE", "BLACK");

    private final UserRepository quviUserRepository;
    private final SettingService settingService;
    private final UniverseService universeService;
    private final UserRoleService userRoleService;
    private final DeletedUserIdService deletedUserIds;

    @Transactional(readOnly = true)
    public List<UserResponseDto> listUsers() {
        User currentUser = AuthContext.getCurrentUser();
        if (currentUser == null) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHENTICATED);
        }

        List<User> users;
        if (AuthContext.isDeploymentWide()) {
            users = quviUserRepository.findAllLive();
        } else {
            Long universeId = settingService.universeIdOf(currentUser.getUserId());
            if (universeId == null) {
                users = List.of();
            } else {
                users = new ArrayList<>(quviUserRepository.findLiveByUniverseId(universeId));
                // 배정이 빈 계정은 배포 기본 범위에 선다 — 그 범위의 Admin 목록에서 빠지면 자기 범위의 사람을 못 본다.
                if (Objects.equals(universeId, settingService.deploymentDefaultUniverseId())) {
                    users.addAll(quviUserRepository.findLiveUnassigned());
                }
            }
        }

        Map<String, List<RoleGrantDto>> grants = userRoleService.grantsOf(users);
        Map<Long, String> universeNames = universeService.namesOf(
                users.stream().map(u -> settingService.effectiveUniverseId(u.getUniverseId())).toList());
        return users.stream()
                .map(u -> {
                    Long universeId = settingService.effectiveUniverseId(u.getUniverseId());
                    UserResponseDto dto = new UserResponseDto(u, universeId, universeNames.get(universeId),
                            grants.getOrDefault(u.getUserId(), List.of()));
                    dto.setLinkEntry(u.isLinkEntryAllowed());
                    dto.setUiProbe(u.uiProbeMode().code());
                    return dto;
                })
                .toList();
    }

    /**
     * UI 점검 문이 세울 수 있는 계정 — 허락이 꺼져 있지 않고 지금 들어올 수 있는(삭제·회수·만료가 아닌) 계정만.
     *
     * <p>계약: 호출자 판정은 컨트롤러의 API key 검증 하나뿐이다. 행위자 없이 불리므로 범위 필터가 없다 — 키를 쥔 쪽에 계정 이름을
     * 더 넘기지 않도록 {@link UiProbeAccountDto} 에는 로그인 id 와 점검에 필요한 칸만 싣는다.
     */
    @Transactional(readOnly = true)
    public List<UiProbeAccountDto> uiProbeAccounts() {
        List<User> users = quviUserRepository.findAllLiveUiProbeAllowed().stream()
                .filter(User::isUsableNow)
                .toList();
        Map<String, List<RoleGrantDto>> grants = userRoleService.grantsOf(users);
        Map<Long, String> universeNames = universeService.namesOf(
                users.stream().map(u -> settingService.effectiveUniverseId(u.getUniverseId())).toList());
        return users.stream()
                .map(u -> {
                    Long universeId = settingService.effectiveUniverseId(u.getUniverseId());
                    List<String> roles = grants.getOrDefault(u.getUserId(), List.of()).stream()
                            .map(grant -> grant.role().name())
                            .distinct()
                            .toList();
                    return new UiProbeAccountDto(u.getUserId(), u.uiProbeMode().code(), universeId,
                            universeNames.get(universeId), roles);
                })
                .toList();
    }

    /** 로그인한 본인의 행. 남을 물어볼 수 없으므로 별도 권한 판정이 없다. */
    @Transactional(readOnly = true)
    public UserResponseDto getMe() {
        User currentUser = AuthContext.getCurrentUser();
        if (currentUser == null) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHENTICATED);
        }
        return toDto(currentUser);
    }

    @Transactional(readOnly = true)
    public AccountState accountStateOf(String userId) {
        return quviUserRepository.findLive(userId)
                .map(user -> user.isUsableNow() ? AccountState.ACTIVE : AccountState.STOPPED)
                .orElseGet(() -> deletedUserIds.isBlocked(userId) ? AccountState.BLOCKED : AccountState.NONE);
    }

    /** 화면 언어는 사람의 것이라 본인만 고친다. 허용 값 밖은 저장하지 않는다 — 화면이 고를 언어 파일이 없다. */
    @Transactional
    public void updateMyUiLanguage(String userId, String uiLanguage) {
        UiLanguage language = UiLanguage.of(uiLanguage)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_UI_LANGUAGE));
        User user = quviUserRepository.findLive(userId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        user.chooseUiLanguage(language.code());
        quviUserRepository.save(user);
    }

    /** 화면 밝기도 사람의 것이라 본인만 고친다. 운영자 console 과 chat part 가 같은 값을 그린다. */
    @Transactional
    public void updateMyUiTheme(String userId, String uiTheme) {
        if (!UI_THEMES.contains(uiTheme)) {
            throw new BusinessException(ExceptionMessage.INVALID_UI_THEME);
        }
        User user = quviUserRepository.findLive(userId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        user.chooseUiTheme(uiTheme);
        quviUserRepository.save(user);
    }

    private UserResponseDto toDto(User user) {
        Long universeId = settingService.universeIdOf(user.getUserId());
        UserResponseDto dto = new UserResponseDto(user, universeId, universeService.nameOf(universeId),
                userRoleService.grantsOf(user));
        dto.setLinkEntry(user.isLinkEntryAllowed());
        dto.setUiProbe(user.uiProbeMode().code());
        return dto;
    }
}
