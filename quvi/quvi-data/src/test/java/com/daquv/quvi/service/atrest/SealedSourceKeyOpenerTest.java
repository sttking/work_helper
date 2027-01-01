package com.daquv.quvi.service.atrest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * Purpose: invariant — a sealed source key opens only when every host it is about to be sent to is one of the hosts sealed
 * with it, whole host against whole host and whatever the letter case; a sealed value that names no hosts (a DB Source
 * password's) is not a source key. Every refusal says why and may name the slot and the hosts, never the key.
 *
 * Rule: DP-I9
 */
class SealedSourceKeyOpenerTest {

    private static final String KEY = "src-key-7/Q+x";

    private final SealedPasswordOpener opener = SealedPasswordOpener.withKeys(AgeFixtures.KEY_1);

    @Test
    void aSealedSourceKeyOpensForAHostItListsWhateverTheLetterCase() {
        SealedPasswordOpener.OpenedKey opened = opener.openKey(AgeFixtures.SEALED_SOURCE_KEY, Set.of("api.example.com"));

        assertThat(opened.key()).isEqualTo(KEY);
        assertThat(opened.slot()).isEqualTo("open-api.rates");
        assertThat(opened.hosts()).containsExactly("api.example.com", "api2.example.com");
        assertThat(opener.openKey(AgeFixtures.SEALED_SOURCE_KEY, Set.of("API2.example.COM")).key()).isEqualTo(KEY);
    }

    @Test
    void aHostThatIsNotListedIsRefusedAndTheReasonNamesTheSlotAndHostsButNotTheKey() {
        assertThatThrownBy(() -> opener.openKey(AgeFixtures.SEALED_SOURCE_KEY, Set.of("collector.example.net")))
                .isInstanceOf(SealedPasswordOpener.Rejected.class)
                .hasMessageContaining("open-api.rates").hasMessageContaining("api.example.com")
                .hasMessageContaining("collector.example.net")
                .message().doesNotContain(KEY);
    }

    @Test
    void aHostThatOnlyContainsAListedOneIsNotThatHost() {
        for (String near : List.of("evil-api.example.com", "api.example.com.example.net", "example.com",
                "sub.api.example.com")) {
            assertThatThrownBy(() -> opener.openKey(AgeFixtures.SEALED_SOURCE_KEY, Set.of(near)))
                    .as(near).isInstanceOf(SealedPasswordOpener.Rejected.class);
        }
    }

    @Test
    void everyHostTheKeyGoesToMustBeListedAndAKeySentNowhereIsRefused() {
        assertThat(opener.openKey(AgeFixtures.SEALED_SOURCE_KEY, List.of("api.example.com", "api2.example.com")).key())
                .isEqualTo(KEY);
        assertThatThrownBy(() -> opener.openKey(AgeFixtures.SEALED_SOURCE_KEY,
                List.of("api.example.com", "collector.example.net"))).isInstanceOf(SealedPasswordOpener.Rejected.class);
        assertThatThrownBy(() -> opener.openKey(AgeFixtures.SEALED_SOURCE_KEY, Set.of()))
                .isInstanceOf(SealedPasswordOpener.Rejected.class);
    }

    @Test
    void aSealedValueWithoutHostsIsNotASourceKey() {
        assertThatThrownBy(() -> opener.openKey(AgeFixtures.SEALED_RO, Set.of("api.example.com")))
                .isInstanceOf(SealedPasswordOpener.Rejected.class)
                .hasMessageContaining("names no hosts").hasMessageContaining("psql-dev.serp_ro")
                .message().doesNotContain("p@ss w0rd");
    }

    @Test
    void hostsThatAreNotAListOfNamesAreRefusedAsNotOfTheFormat() {
        assertThatThrownBy(() -> opener.openKey(AgeFixtures.SEALED_SOURCE_KEY_BAD_HOSTS, Set.of("api.example.com")))
                .isInstanceOf(SealedPasswordOpener.Rejected.class).hasMessageContaining("version 1")
                .message().doesNotContain("bad-hosts-key");
    }

    @Test
    void aDeploymentWithoutASealKeyOrAnotherKeyOpensNoSourceKey() {
        assertThatThrownBy(() -> SealedPasswordOpener.none().openKey(AgeFixtures.SEALED_SOURCE_KEY,
                Set.of("api.example.com")))
                .isInstanceOf(SealedPasswordOpener.Rejected.class).hasMessageContaining("no sealed values");
        assertThatThrownBy(() -> SealedPasswordOpener.withKeys(AgeFixtures.KEY_2).openKey(AgeFixtures.SEALED_SOURCE_KEY,
                Set.of("api.example.com")))
                .isInstanceOf(SealedPasswordOpener.Rejected.class).hasMessageContaining("could not be opened");
    }
}
