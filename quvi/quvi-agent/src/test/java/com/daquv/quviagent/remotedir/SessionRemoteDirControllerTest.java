package com.daquv.quviagent.remotedir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.store.SessionStore;

/**
 * invariant — a conversation's remote servers are changed only by the person who made it. Another participant reads the list and
 * whether the maker's app is linked, and never the servers the maker may attach nor where the maker worked before; a refused
 * change answers the person's words. A change made is signalled on every participant's list stream, so a card waiting for the
 * app's picker reads the list again; a refused one is not.
 *
 * Rule: RD-C1
 */
class SessionRemoteDirControllerTest {

    private final SessionStore sessions = mock(SessionStore.class);
    private final SessionRemoteDirs remoteDirs = mock(SessionRemoteDirs.class);
    private final SessionRemoteDirController controller = new SessionRemoteDirController(
            auth -> Optional.ofNullable(auth).map(PersonKey::new), sessions, remoteDirs);

    private static final SessionRemoteDirs.Candidate BOX =
            new SessionRemoteDirs.Candidate("box-1", "fleet", 2, "vpn", true, null, "user1", null);
    private static final SessionRemoteDirs.AttachedDir ATTACHED =
            new SessionRemoteDirs.AttachedDir("box-1", "box-1", "fleet", "~/work", 2, "user1", null);
    private static final SessionRemoteDirs.RecentDir RECENT = new SessionRemoteDirs.RecentDir("box-1", "~/work", 3, "2026-12-01T09:00:00Z");
    private static final SessionRemoteDirs.RemoteDirsState STATE =
            new SessionRemoteDirs.RemoteDirsState(true, "PC-1", List.of(ATTACHED), List.of(BOX), List.of(RECENT));

    private static SessionStore.SessionInfo info(String owner) {
        return new SessionStore.SessionInfo("s1", "idle", 0, "0", owner, "t", 0, null, null, false);
    }

    @Test
    void aParticipantReadsWhatIsAttachedAndNothingOfTheMakersOtherServers() {
        when(sessions.find("s1", "guest")).thenReturn(Optional.of(info("maker")));
        when(remoteDirs.state("s1", "maker")).thenReturn(STATE);

        ResponseEntity<?> r = controller.read("guest", "s1");

        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(r.getBody()).isEqualTo(new SessionRemoteDirController.ReadResponse(true, List.of(ATTACHED)));
    }

    @Test
    void onlyTheMakerAddsAndARefusalIsSaidInWords() {
        when(sessions.find("s1", "guest")).thenReturn(Optional.of(info("maker")));
        when(sessions.find("s1", "maker")).thenReturn(Optional.of(info("maker")));

        ResponseEntity<?> add = controller.add("guest", "s1", new SessionRemoteDirController.AddRequest("box-1", "box-1", "~/work"));

        assertThat(add.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(((SessionRemoteDirController.MutationFailResponse) add.getBody()).reason()).isNotBlank();
        verify(remoteDirs, never()).add(anyString(), anyString(), anyString(), anyString(), anyString());
        verify(sessions, never()).markListChanged(anyString());

        when(remoteDirs.add("s1", "maker", "box-1", "box-1", "~/work")).thenReturn(SessionRemoteDirs.MutationResult.success(STATE));
        assertThat(controller.add("maker", "s1", new SessionRemoteDirController.AddRequest("box-1", "box-1", "~/work")).getBody())
                .isEqualTo(new SessionRemoteDirController.MutationOkResponse(true));
        verify(sessions).markListChanged("s1");

        when(remoteDirs.add("s1", "maker", "box-1", "box-1", "work"))
                .thenReturn(SessionRemoteDirs.MutationResult.failure("a sentence for the person"));
        ResponseEntity<?> refused = controller.add("maker", "s1", new SessionRemoteDirController.AddRequest("box-1", "box-1", "work"));
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(((SessionRemoteDirController.MutationFailResponse) refused.getBody()).reason()).isEqualTo("a sentence for the person");
        verify(sessions, times(1)).markListChanged("s1");
    }
}
