package com.daquv.quviagent.nativeapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.InetAddress;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.daquv.quviagent.atrest.DeploymentSecrets;
import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.nativeapp.NetRelayAdmission.Answer;
import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.store.SessionStore;

/**
 * invariant — a sandbox's connection goes through the person's PC only for a conversation that can still run, whose switch is on,
 * to an address that is not public, while the maker's app is linked; each refusal is its own status with one line of words.
 *
 * Rule: SHL-C10, SBX-I14
 */
class NetRelayAdmissionTest {

    private final SessionOwners owners = mock(SessionOwners.class);
    private final SessionStore sessions = mock(SessionStore.class);
    private final SessionPcNets nets = mock(SessionPcNets.class);
    private final NativeLinks links = mock(NativeLinks.class);
    private final NetRelayToken tokens;
    private final NetRelayAdmission admission;

    NetRelayAdmissionTest() {
        DeploymentSecrets secrets = mock(DeploymentSecrets.class);
        when(secrets.derive(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString())).thenReturn(new byte[32]);
        tokens = new NetRelayToken(new SignedPayloads(secrets, java.time.Clock.systemUTC()));
        admission = new NetRelayAdmission(tokens, owners, sessions, nets, links, host -> {
            try {
                return host.equals("db.corp") ? List.of(InetAddress.getByName("10.0.0.7")) : List.of(InetAddress.getByName("8.8.8.8"));
            } catch (java.net.UnknownHostException e) {
                throw new IllegalStateException(e);
            }
        });
        when(owners.of("s1")).thenReturn(Optional.of(new SessionOwners.Standing("maker", null, SessionOwners.State.ACTIVE)));
        when(nets.isOn("s1")).thenReturn(true);
        when(links.isLinkedAnywhere("maker")).thenReturn(true);
        when(sessions.find("s1", "maker")).thenReturn(Optional.of(new SessionStore.SessionInfo("s1", "idle", 0, "0", "maker", "Q4 numbers", 0, null, null, false)));
    }

    private String bearer() {
        return "Bearer " + tokens.of("s1");
    }

    private void refused(Answer a, HttpStatus status, String line) {
        assertThat(a.refused()).as("refused").isNotNull();
        assertThat(a.refused().status()).isEqualTo(status);
        assertThat(a.refused().line()).isEqualTo(line);
    }

    @Test
    void aConnectionForAnAdmittedConversationNamesTheMakerTheTitleAndTheAddress() {
        Answer a = admission.admit(bearer(), "DB.Corp", "5432");

        assertThat(a.admitted()).isEqualTo(new NetRelayAdmission.Admitted("s1", "maker", "Q4 numbers", "db.corp", 5432));
    }

    @Test
    void anAddressThatCannotBeReadIs400() {
        for (String[] bad : new String[][] {{"", "1"}, {"db.corp", "0"}, {"db.corp", "70000"}, {"db.corp", "x"}, {"a/b", "1"}, {"u@h", "1"}, {"a b", "1"}}) {
            refused(admission.admit(bearer(), bad[0], bad[1]), HttpStatus.BAD_REQUEST, NetRelayAdmission.BAD_ADDRESS);
        }
    }

    @Test
    void aTokenThatIsNotAConversationsThatCanRunIs401() {
        refused(admission.admit(null, "db.corp", "1"), HttpStatus.UNAUTHORIZED, NetRelayAdmission.BAD_TOKEN);
        refused(admission.admit("Bearer nonsense", "db.corp", "1"), HttpStatus.UNAUTHORIZED, NetRelayAdmission.BAD_TOKEN);
        when(owners.of("s1")).thenReturn(Optional.of(new SessionOwners.Standing("maker", null, SessionOwners.State.ENDED)));
        refused(admission.admit(bearer(), "db.corp", "1"), HttpStatus.UNAUTHORIZED, NetRelayAdmission.BAD_TOKEN);
        when(owners.of("s1")).thenReturn(Optional.empty());
        refused(admission.admit(bearer(), "db.corp", "1"), HttpStatus.UNAUTHORIZED, NetRelayAdmission.BAD_TOKEN);
    }

    @Test
    void theSwitchOffThePublicAndLocalAddressesAndNoAppEachAreRefused() {
        when(nets.isOn("s1")).thenReturn(false);
        refused(admission.admit(bearer(), "db.corp", "1"), HttpStatus.FORBIDDEN, NetRelayAdmission.OFF);
        when(nets.isOn("s1")).thenReturn(true);

        refused(admission.admit(bearer(), "example.com", "443"), HttpStatus.FORBIDDEN, NetRelayAdmission.PUBLIC);
        refused(admission.admit(bearer(), "8.8.8.8", "53"), HttpStatus.FORBIDDEN, NetRelayAdmission.PUBLIC);
        refused(admission.admit(bearer(), "127.0.0.1", "80"), HttpStatus.FORBIDDEN, NetRelayAdmission.LOCAL);
        refused(admission.admit(bearer(), "169.254.169.254", "80"), HttpStatus.FORBIDDEN, NetRelayAdmission.LOCAL);

        when(links.isLinkedAnywhere("maker")).thenReturn(false);
        refused(admission.admit(bearer(), "db.corp", "1"), HttpStatus.FORBIDDEN, NetRelayAdmission.NOT_LINKED);
    }
}
