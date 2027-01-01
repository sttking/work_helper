package com.daquv.quvi.service.user;

import com.daquv.quvi.fixture.AccountRows;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.ActorRoles;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.user.DelegatedActor.Kind;

/**
 * Purpose: invariant — 위임 신원(REST API key·WebSocket handshake)의 행위자는 저장된 사용 가능한 계정이거나, 행이 없고 지워진 id 가 아니며
 * 배포에 기본 Universe 가 있을 때의 역할 없는 비영속 사용자로만 선다. 이 판정이 한 자리라서 두 문이 같은 행위자를 다르게 세우지 않는다.
 */
class DelegatedActorDecisionTest {

    private UserRepository users;
    private DeletedUserIdService deletedUserIds;

    @BeforeEach
    void noRowNoDeletedId() {
        users = mock(UserRepository.class);
        deletedUserIds = mock(DeletedUserIdService.class);
        when(users.findLive("who")).thenReturn(Optional.empty());
    }

    private DelegatedActor decide(Long defaultUniverseId) {
        return ActorRoles.over(users, deletedUserIds, defaultUniverseId).actorFor("who");
    }

    @Test
    void aStoredUsableAccountStandsAsItself() {
        when(users.findLive("who")).thenReturn(Optional.of(UserFixtures.createUser("who")));

        DelegatedActor actor = decide(null);

        assertThat(actor.kind()).isEqualTo(Kind.LIVE);
        assertThat(actor.details().getUserId()).isEqualTo("who");
    }

    @Test
    void aStoppedAccountIsRefusedEvenWithADefaultUniverse() {
        User revoked = UserFixtures.createUser("who");
        AccountRows.revokeAt(revoked, LocalDateTime.now().minusMinutes(1));
        when(users.findLive("who")).thenReturn(Optional.of(revoked));

        assertThat(decide(7L).kind()).isEqualTo(Kind.STOPPED);
    }

    @Test
    void anUnregisteredIdStandsAsARolelessUserOnlyWithADefaultUniverse() {
        DelegatedActor withUniverse = decide(7L);

        assertThat(withUniverse.kind()).isEqualTo(Kind.VIRTUAL);
        assertThat(withUniverse.details().getRoles()).isEmpty();
        assertThat(decide(null).kind()).isEqualTo(Kind.NOT_REGISTERED);
    }

    @Test
    void aDeletedIdNeverStandsAsAVirtualUser() {
        when(deletedUserIds.isBlocked("who")).thenReturn(true);

        assertThat(decide(7L).kind()).isEqualTo(Kind.DELETED_ID);
        assertThat(decide(null).kind()).isEqualTo(Kind.DELETED_ID);
    }

    @Test
    void noIdIsNotRegistered() {
        assertThat(ActorRoles.over(users, deletedUserIds, 7L).actorFor(null).kind()).isEqualTo(Kind.NOT_REGISTERED);
    }
}
