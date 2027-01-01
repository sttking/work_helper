package com.daquv.quviagent.mcpregistry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.InetAddress;
import java.net.Socket;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.settings.PersonalMcpServerSetting;

/**
 * boundary — a server a person registered for themselves is not a way into the internal network: every address its name
 * resolves to is judged at each connection, the connection goes to the very address that was judged, and loopback,
 * link-local and address-in-address forms are refused whatever the deployment allows.
 *
 * Rule: PID-I18 · MSV-I19
 */
class PersonalRoutesTest {

    private static final URI SERVER = URI.create("https://mcp.example.com/mcp");

    private final PersonalMcpServerSetting setting = mock(PersonalMcpServerSetting.class);
    private final List<AuditEntry> audit = new ArrayList<>();
    private final Deque<List<String>> answers = new ArrayDeque<>();
    private final List<String> connected = new ArrayList<>();
    private PcRoute route;

    @BeforeEach
    void setUp() {
        privateAllowed(false);
        PersonalRoutes routes = new PersonalRoutes(setting, audit::add);
        routes.network(new PersonalRoutes.Network() {
            @Override
            public InetAddress[] resolve(String host) throws UnknownHostException {
                List<String> now = answers.size() > 1 ? answers.poll() : answers.peek();
                InetAddress[] out = new InetAddress[now.size()];
                for (int i = 0; i < out.length; i++) {
                    out[i] = InetAddress.getByName(now.get(i));
                }
                return out;
            }

            @Override
            public Socket connect(InetAddress address, int port) {
                connected.add(address.getHostAddress() + ":" + port);
                return new Socket();
            }
        });
        route = routes.of("ann");
    }

    private void privateAllowed(boolean allowed) {
        when(setting.limits()).thenReturn(new PersonalMcpServerSetting.Limits(true, List.of(), allowed));
    }

    private void resolvesTo(String... addresses) {
        answers.clear();
        answers.add(List.of(addresses));
    }

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "0.0.0.0", "::1", "::", "169.254.169.254", "fe80::1", "fd00:ec2::254",
            "100.100.100.200", "::ffff:127.0.0.1", "::127.0.0.1", "64:ff9b::a00:1", "64:ff9b:1::a00:1", "2002:a00:1::",
            "2001:0:a00:1::", "2001:db8::1", "224.0.0.1", "255.255.255.255", "198.18.0.1", "192.0.0.8", "ff02::1"})
    void anAddressThatIsNoServersIsRefusedEvenWhereTheInternalNetworkIsAllowed(String address) {
        privateAllowed(true);
        resolvesTo(address);

        assertThatThrownBy(() -> route.open(SERVER)).isInstanceOf(PersonalRoutes.AddressRefused.class);
        assertThatThrownBy(() -> route.check(SERVER)).isInstanceOf(PersonalRoutes.AddressRefused.class);
        assertThat(connected).isEmpty();
        assertThat(audit).allSatisfy(a -> {
            assertThat(a.actor()).isEqualTo("ann");
            assertThat(a.action()).isEqualTo(AuditEntry.Action.PERMISSION_REFUSED);
            assertThat(a.code()).isEqualTo("ADDRESS_NOT_ALLOWED");
        }).hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"10.0.0.5", "172.16.3.4", "172.31.255.1", "192.168.0.10", "100.64.0.1", "fd12:3456::1"})
    void anInternalAddressIsReachedOnlyWhereTheDeploymentAllowsIt(String address) {
        resolvesTo(address);
        assertThatThrownBy(() -> route.open(SERVER)).isInstanceOf(PersonalRoutes.AddressRefused.class);
        assertThat(connected).isEmpty();

        privateAllowed(true);
        assertThat(route.open(SERVER)).isNotNull();
        assertThat(connected).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"140.82.112.5", "172.32.0.1", "100.128.0.1", "192.0.3.1", "198.20.0.1", "2606:50c0:8000::153", "2001:4860:4860::8888"})
    void anAddressOnTheInternetIsReachedOverHttpsOnly(String address) {
        resolvesTo(address);
        assertThat(route.open(SERVER)).isNotNull();

        assertThatThrownBy(() -> route.open(URI.create("http://mcp.example.com/mcp")))
                .isInstanceOf(PersonalRoutes.AddressRefused.class);
        assertThat(connected).hasSize(1);
    }

    @Test
    void oneInternalAddressAmongSeveralRefusesTheName() {
        resolvesTo("140.82.112.5", "10.0.0.5");

        assertThatThrownBy(() -> route.open(SERVER)).isInstanceOf(PersonalRoutes.AddressRefused.class);
        assertThat(connected).isEmpty();
    }

    // 등록할 때는 바깥 주소로 풀리고 부를 때 사내 주소로 풀리는 이름.
    @Test
    void aNameThatTurnsToTheInternalNetworkLaterIsRefusedAndTheJudgedAddressIsTheOneConnectedTo() {
        answers.add(List.of("140.82.112.5"));
        answers.add(List.of("10.0.0.5"));

        route.open(SERVER);
        assertThat(connected).as("resolved once, and connected to what was judged").containsExactly("140.82.112.5:443");
        assertThatThrownBy(() -> route.open(SERVER)).isInstanceOf(PersonalRoutes.AddressRefused.class);
        assertThat(connected).hasSize(1);
    }

    @Test
    void theCertificateIsAlwaysVerifiedAndTheConversationsPcIsNotUsed() {
        assertThat(route.alwaysVerifies()).isTrue();
        assertThat(route.sessionId()).isNull();
    }
}
