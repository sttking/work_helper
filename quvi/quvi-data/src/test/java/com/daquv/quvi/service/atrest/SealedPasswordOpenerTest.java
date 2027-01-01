package com.daquv.quvi.service.atrest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/**
 * Purpose: invariant — a sealed password opens only on a deployment holding a seal key it was sealed to, only as version 1
 * of the sealed format, and only for the login its slot names; every refusal says why without carrying the password or
 * the sealed value. The previous seal keys open what the current one cannot.
 *
 * Rule: SEC-I10
 */
class SealedPasswordOpenerTest {

    private final SealedPasswordOpener opener = SealedPasswordOpener.withKeys(AgeFixtures.KEY_1);

    @Test
    void aSealedValueOpensToItsPasswordAndSlotForTheLoginItNames() {
        SealedPasswordOpener.Opened opened = opener.open(AgeFixtures.SEALED_RO, "serp_ro");

        assertThat(opened.password()).isEqualTo("p@ss w0rd/ü");
        assertThat(opened.slot()).isEqualTo("psql-dev.serp_ro");
    }

    @Test
    void aValueSealedForAnotherLoginIsRefusedAndTheReasonCarriesNoPassword() {
        assertThatThrownBy(() -> opener.open(AgeFixtures.SEALED_BUILD, "serp_ro"))
                .isInstanceOf(SealedPasswordOpener.Rejected.class)
                .hasMessageContaining("psql-dev.serp_build").hasMessageContaining("serp_ro")
                .message().doesNotContain("build-pw-9");
        assertThatThrownBy(() -> opener.open(AgeFixtures.SEALED_RO, null)).isInstanceOf(SealedPasswordOpener.Rejected.class);
        assertThatThrownBy(() -> opener.open(AgeFixtures.SEALED_RO, " ")).isInstanceOf(SealedPasswordOpener.Rejected.class);
    }

    @Test
    void aPasswordOpensForItsLoginWhetherOrNotItsSealedValueAlsoNamesHosts() {
        assertThat(opener.open(AgeFixtures.SEALED_RO, "serp_ro").password()).isEqualTo("p@ss w0rd/ü");
        assertThat(opener.open(AgeFixtures.SEALED_RO_WITH_HOSTS, "serp_ro").password()).isEqualTo("ro-pw-hosts");
        assertThatThrownBy(() -> opener.open(AgeFixtures.SEALED_RO_WITH_HOSTS, "serp_build"))
                .isInstanceOf(SealedPasswordOpener.Rejected.class);
    }

    @Test
    void aDeploymentWithoutASealKeyTakesNoSealedValue() {
        assertThat(SealedPasswordOpener.none().enabled()).isFalse();
        assertThatThrownBy(() -> SealedPasswordOpener.none().open(AgeFixtures.SEALED_RO, "serp_ro"))
                .isInstanceOf(SealedPasswordOpener.Rejected.class).hasMessageContaining("no sealed values");
    }

    @Test
    void aValueSealedToAnotherKeyOrNotOfTheFormatIsRefused() {
        assertThatThrownBy(() -> opener.open(AgeFixtures.SEALED_TO_KEY2, "serp_ro"))
                .isInstanceOf(SealedPasswordOpener.Rejected.class).hasMessageContaining("could not be opened");
        assertThatThrownBy(() -> opener.open(AgeFixtures.SEALED_V2, "serp_ro"))
                .isInstanceOf(SealedPasswordOpener.Rejected.class).hasMessageContaining("version 1");
        assertThatThrownBy(() -> opener.open(AgeFixtures.SEALED_NO_PASSWORD, "serp_ro"))
                .isInstanceOf(SealedPasswordOpener.Rejected.class).hasMessageContaining("version 1");
        assertThatThrownBy(() -> opener.open(AgeFixtures.SEALED_NOT_JSON, "serp_ro"))
                .isInstanceOf(SealedPasswordOpener.Rejected.class).hasMessageContaining("version 1");
    }

    @Test
    void aPreviousKeyOpensWhatTheCurrentOneCannot() {
        SealedPasswordOpener rotating = SealedPasswordOpener.withKeys(AgeFixtures.KEY_2, AgeFixtures.KEY_1);

        assertThat(rotating.open(AgeFixtures.SEALED_RO, "serp_ro").password()).isEqualTo("p@ss w0rd/ü");
        assertThat(rotating.open(AgeFixtures.SEALED_TO_KEY2, "serp_ro").password()).isEqualTo("rot-pw");
    }

    @Test
    void thePreviousKeysWithoutACurrentOneRefuseStartup() {
        assertThatThrownBy(() -> new SealedPasswordOpener("", AgeFixtures.KEY_1)).isInstanceOf(IllegalStateException.class);
        assertThat(new SealedPasswordOpener("", "").enabled()).isFalse();
        assertThat(new SealedPasswordOpener(AgeFixtures.KEY_1, AgeFixtures.KEY_2).enabled()).isTrue();
    }

    @Test
    void aBadKeyLineRefusesStartupWithoutEchoingTheLine() {
        assertThatThrownBy(() -> new SealedPasswordOpener("not-a-key-line-xyz", ""))
                .isInstanceOf(IllegalStateException.class).message().doesNotContain("not-a-key-line-xyz");
    }
}
