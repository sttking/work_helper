package com.daquv.quviagent.nativeapp;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.nativeapp.NetAddresses.Way;

/**
 * invariant — only an address that is not public goes through the person's PC: a public one never does (the PC is no way out to the
 * internet), loopback and link-local ones are the sandbox's own, and a name that points at both is not half-carried.
 *
 * Rule: SBX-I14
 */
class NetAddressesTest {

    private static InetAddress ip(String text) {
        try {
            return InetAddress.getByName(text);
        } catch (java.net.UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void literalsAreJudgedByThemselves() {
        for (String pc : new String[] {"10.1.2.3", "172.16.0.1", "172.31.255.255", "192.168.1.1", "100.64.0.1", "100.127.255.255", "fd00::1"}) {
            assertThat(NetAddresses.of(pc, h -> List.of())).as(pc).isEqualTo(Way.PC);
        }
        for (String pub : new String[] {"8.8.8.8", "172.32.0.1", "172.15.0.1", "100.128.0.1", "100.63.0.1", "2606:4700::1"}) {
            assertThat(NetAddresses.of(pub, h -> List.of())).as(pub).isEqualTo(Way.PUBLIC);
        }
        for (String local : new String[] {"127.0.0.1", "0.0.0.0", "169.254.169.254", "::1", "::", "fe80::1", "[::1]"}) {
            assertThat(NetAddresses.of(local, h -> List.of())).as(local).isEqualTo(Way.LOCAL);
        }
    }

    @Test
    void anIpv4MappedAddressIsItsIpv4One() {
        assertThat(NetAddresses.of("::ffff:10.0.0.5", h -> List.of())).isEqualTo(Way.PC);
        assertThat(NetAddresses.of("::ffff:8.8.8.8", h -> List.of())).isEqualTo(Way.PUBLIC);
    }

    @Test
    void aNameIsJudgedByEveryAddressItResolvesTo() {
        assertThat(NetAddresses.of("db.corp", h -> List.of(ip("10.0.0.1"), ip("10.0.0.2")))).isEqualTo(Way.PC);
        assertThat(NetAddresses.of("both.corp", h -> List.of(ip("10.0.0.1"), ip("8.8.8.8")))).as("one public makes it public").isEqualTo(Way.PUBLIC);
        assertThat(NetAddresses.of("loop.corp", h -> List.of(ip("10.0.0.1"), ip("127.0.0.1")))).as("one local makes it local").isEqualTo(Way.LOCAL);
    }

    @Test
    void aNameThatDoesNotResolveHereIsLeftToThePcToResolve() {
        assertThat(NetAddresses.of("only-on-the-vpn.corp", h -> List.of())).isEqualTo(Way.PC);
    }

    @Test
    void theHostIsComparedLowerCaseWithoutBracketsOrATrailingDot() {
        assertThat(NetAddresses.bare(" [FE80::1] ")).isEqualTo("fe80::1");
        assertThat(NetAddresses.bare("DB.Corp.")).isEqualTo("db.corp");
    }
}
