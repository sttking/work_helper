package com.daquv.quvi.fixture;

import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.user.DeletedUserIdService;
import com.daquv.quvi.service.user.UserRoleService;

import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/** 위임 행위자 판정({@link UserRoleService#actorFor})을 실제로 돌리는 UserRoleService — 저장된 사람은 역할이 없다. */
public final class ActorRoles {

    private ActorRoles() {
    }

    public static UserRoleService over(UserRepository users, DeletedUserIdService deletedUserIds, Long defaultUniverseId) {
        SettingService settings = mock(SettingService.class);
        lenient().when(settings.deploymentDefaultUniverseId()).thenReturn(defaultUniverseId);
        return over(users, deletedUserIds, settings);
    }

    public static UserRoleService over(UserRepository users, DeletedUserIdService deletedUserIds, SettingService settings) {
        return new UserRoleService(mock(UserRoleRepository.class), users, deletedUserIds, settings);
    }
}
