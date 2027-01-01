package com.daquv.quviagent.remotedir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.atrest.AgeIdentityTest;
import com.daquv.quviagent.atrest.DeploymentSecrets;
import com.daquv.quviagent.pccall.PcCalls;

/**
 * invariant — accounts a server's command printed encrypted are opened only by the id of a text in the output of the person's own
 * command in that conversation, together with the server and the command it came from, and nothing that prints them shows a secret.
 *
 * The secret of a client registered in advance is read the same way, and neither kind of text opens as the other.
 *
 * Rule: RD-I31, SEC-I8
 */
class SealedAccountsTest {

    // Made by age 1.2.1 to AgeIdentityTest.RECIPIENT, with made-up values.
    private static final String CLIENT = """
            -----BEGIN AGE ENCRYPTED FILE-----
            YWdlLWVuY3J5cHRpb24ub3JnL3YxCi0+IFgyNTUxOSBTLzdlRDBqRGdrZHU1bW56
            c2ZTMmt5S2dvbzhIYmYyc0xPSHZZdXg4MFQwCkZocEZEa1FsczNkU0IxYjFjWWpB
            eU12eko2dHF3aFhPL1RBQjVXRHlJSkkKLS0tIERqY0duUUtSMzMySGVER1c3RUNl
            Q1lObnVndkJkNUhCZVNqQ0Jtb2VyckEKJI8rlyT9uOd0+uAefcEhF6qHuCyAZ7Rk
            Vz9rWMvWdCHN6y3eGMPR+RiL0RAV9BL9pwgqfHJiRVA2QXYNx9FoXvGHC45pmAYt
            R6tP/wPcOrvrM11TapBo1K9Egaw1LulQq6FUDPe1K+mCXlOtjpXFFhe7a61YYBkO
            b5ylN7fX8AAD3yPD37FWdh/iQUgAbBM=
            -----END AGE ENCRYPTED FILE-----""";
    private static final String CLIENT_ID = "a53a8995a9818c88dfd5";

    private final PcCalls calls = mock(PcCalls.class);
    private final DeploymentSecrets secrets = mock(DeploymentSecrets.class);
    private final SealedAccounts sealed = new SealedAccounts(secrets, calls);

    {
        when(secrets.get(anyString())).thenReturn(AgeIdentityTest.KEY);
        when(calls.recentOutputs("s1", "dm")).thenReturn(List.of(
                new PcCalls.Output("c-2", "box-2", "ls", "nothing here"),
                new PcCalls.Output("c-3", "box-3", "seal-client", CLIENT + "\n"),
                new PcCalls.Output("c-1", "box-1", "seal-them", AgeIdentityTest.SEALED + "\n\nid: " + AgeIdentityTest.SEALED_ID + "\n")));
    }

    @Test
    void theTextIsTakenFromTheCommandThatPrintedIt() {
        SealedAccounts.Opened read = sealed.open("s1", "dm", AgeIdentityTest.SEALED_ID).orElseThrow();

        assertThat(read.host()).isEqualTo("box-1");
        assertThat(read.command()).isEqualTo("seal-them");
        assertThat(read.callId()).isEqualTo("c-1");
        assertThat(read.accounts()).containsOnlyKeys("acme", "beta");
        assertThat(read.accounts().get("acme").target().password()).isEqualTo("zz-fake-pw-1");
        assertThat(read.accounts().get("acme").sudoPassword()).isEqualTo("zz-fake-sudo-1");
        assertThat(read.accounts().get("beta").sudoPassword()).isNull();
        assertThat(read + " " + read.accounts()).doesNotContain("zz-fake");
    }

    @Test
    void anotherConversationsOrPersonsTextOrAnotherIdIsNothing() {
        assertThat(sealed.open("s2", "dm", AgeIdentityTest.SEALED_ID)).isEmpty();
        assertThat(sealed.open("s1", "someone-else", AgeIdentityTest.SEALED_ID)).isEmpty();
        assertThat(sealed.open("s1", "dm", "0".repeat(20))).isEmpty();
        assertThat(sealed.open(null, "dm", AgeIdentityTest.SEALED_ID)).isEmpty();
    }

    @Test
    void aTextToAnotherKeyIsNothing() {
        when(secrets.get(anyString())).thenReturn(new byte[32]);

        assertThat(sealed.open("s1", "dm", AgeIdentityTest.SEALED_ID)).isEmpty();
    }

    @Test
    void aClientsSecretComesWithTheAddressAndTheClientItIsFor() {
        SealedAccounts.OpenedClient read = sealed.openClient("s1", "dm", CLIENT_ID).orElseThrow();

        assertThat(read).isEqualTo(new SealedAccounts.OpenedClient("c-3", "box-3", "seal-client", "https://erp.example.com/mcp", "client-1",
                "zz-fake-secret-1"));
        assertThat(read.toString()).doesNotContain("zz-fake");
        assertThat(sealed.openClient("s1", "someone-else", CLIENT_ID)).isEmpty();
        assertThat(sealed.openClient("s1", "dm", AgeIdentityTest.SEALED_ID)).isEmpty();
        assertThat(sealed.open("s1", "dm", CLIENT_ID)).isEmpty();
    }
}
