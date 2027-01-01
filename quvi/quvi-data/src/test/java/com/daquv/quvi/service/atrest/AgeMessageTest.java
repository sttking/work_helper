package com.daquv.quvi.service.atrest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Purpose: boundary — an armored age message made by the age tool opens with the X25519 identity it was sealed to and
 * with no other: a wrong key, a damaged header or payload and a message of another format all fail the same way, and the
 * recipient public key derived from an identity is the one the tool prints.
 */
class AgeMessageTest {

    @Test
    void aMessageSealedByTheAgeToolOpensWithItsIdentity() throws Exception {
        byte[] plain = AgeMessage.decrypt(AgeFixtures.SEALED_RO, List.of(AgeMessage.parseIdentity(AgeFixtures.KEY_1)));

        assertThat(new String(plain, StandardCharsets.UTF_8))
                .isEqualTo("{\"v\":1,\"slot\":\"psql-dev.serp_ro\",\"password\":\"p@ss w0rd/ü\"}");
    }

    @Test
    void theRecipientDerivedFromAnIdentityIsTheOneTheToolPrints() {
        assertThat(AgeMessage.recipientOf(AgeMessage.parseIdentity(AgeFixtures.KEY_1))).isEqualTo(AgeFixtures.RECIPIENT_1);
    }

    @Test
    void anotherIdentityDoesNotOpenIt() {
        assertThatThrownBy(() -> AgeMessage.decrypt(AgeFixtures.SEALED_RO,
                List.of(AgeMessage.parseIdentity(AgeFixtures.KEY_2)))).isInstanceOf(AgeMessage.Unreadable.class);
    }

    @Test
    void theIdentityAmongSeveralOpensIt() throws Exception {
        byte[] plain = AgeMessage.decrypt(AgeFixtures.SEALED_TO_KEY2, List.of(AgeMessage.parseIdentity(AgeFixtures.KEY_1),
                AgeMessage.parseIdentity(AgeFixtures.KEY_2)));

        assertThat(new String(plain, StandardCharsets.UTF_8)).contains("rot-pw");
    }

    @Test
    void aDamagedPayloadOrHeaderDoesNotOpen() {
        List<byte[]> keys = List.of(AgeMessage.parseIdentity(AgeFixtures.KEY_1));
        String[] lines = AgeFixtures.SEALED_RO.strip().split("\n");
        // 아머의 base64 한 글자를 바꾼다 — 머리(MAC)와 본문(AEAD) 어느 쪽이든 닫힌다.
        for (int line : new int[] {2, 4, 6}) {
            String[] copy = lines.clone();
            char c = copy[line].charAt(10);
            copy[line] = copy[line].substring(0, 10) + (c == 'A' ? 'B' : 'A') + copy[line].substring(11);
            String damaged = String.join("\n", copy);
            assertThatThrownBy(() -> AgeMessage.decrypt(damaged, keys)).isInstanceOf(AgeMessage.Unreadable.class);
        }
    }

    @Test
    void whatIsNotAnArmoredAgeMessageDoesNotOpen() {
        List<byte[]> keys = List.of(AgeMessage.parseIdentity(AgeFixtures.KEY_1));

        assertThat(AgeMessage.looksArmored("p@ssw0rd")).isFalse();
        assertThat(AgeMessage.looksArmored("-----BEGIN PRIVATE KEY-----")).isFalse();
        assertThat(AgeMessage.looksArmored(AgeFixtures.SEALED_RO)).isTrue();
        assertThatThrownBy(() -> AgeMessage.decrypt("p@ssw0rd", keys)).isInstanceOf(AgeMessage.Unreadable.class);
        assertThatThrownBy(() -> AgeMessage.decrypt("-----BEGIN AGE ENCRYPTED FILE-----\n!!!\n-----END AGE ENCRYPTED FILE-----",
                keys)).isInstanceOf(AgeMessage.Unreadable.class);
    }

    @Test
    void aLineThatIsNotAnIdentityIsRefused() {
        assertThatThrownBy(() -> AgeMessage.parseIdentity(AgeFixtures.RECIPIENT_1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AgeMessage.parseIdentity("AGE-SECRET-KEY-1QQQQ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AgeMessage.parseIdentity("")).isInstanceOf(IllegalArgumentException.class);
    }
}
