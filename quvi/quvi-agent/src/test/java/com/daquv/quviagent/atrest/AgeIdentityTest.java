package com.daquv.quviagent.atrest;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;

import org.junit.jupiter.api.Test;

/**
 * boundary — what age itself encrypts to this server's recipient opens here, another recipient's stanza before it included, and a
 * text cut or changed anywhere, or to another key, opens as nothing. The key and the text were made by age 1.4.0 with made-up values.
 *
 * Rule: RD-I31
 */
public class AgeIdentityTest {

    public static final byte[] KEY = HexFormat.of().parseHex("8e22f612ed7067703f42f00d3efe35a62c39bacbb3cf5028eae2df45e2d17433");
    public static final String RECIPIENT = "age1re0zw4eelsxr2p4jrqvx69uzqk5p7qamu2mkdwzvdfa2x2ur5drsf48qky";
    public static final String SEALED = """
            -----BEGIN AGE ENCRYPTED FILE-----
            YWdlLWVuY3J5cHRpb24ub3JnL3YxCi0+IFgyNTUxOSAyWDNtMHZuWEU1bUdmMm5H
            bjY4NUFzUGgzSUg3MnlXWFFFbTlNNnFEbEhvCm52a1I3djlkelVxVEVJUVM3UGZR
            b2RlT1Q4Vm44dERlSU5IOGJqeWhYb0kKLT4gWDI1NTE5IEFnMnNGMWZIRStRdXVm
            QzVueWpQSHF0NUhQQjhYc1Ztdml3d1k3RmRWU3MKdk4xSkFLb1dBbVZOVGVBT3Bj
            czFKaVVhcGduN21ZclBaYmcvMU52RkFKRQotLS0gNTkzckMzblZsUW8rTjM1UXhx
            TE5jbUlkS1JHMU1lRE9pdWRNbTAveWFlNArbyxmEvkjIJbD08knawnOrn2ntbeRe
            9/v9xLdbQFWGYmvq2zMCtkhglBj55B3aY7aHbKHdhjTqkXiE7br/9rfjqs1NvjxG
            EjQw0KA6wQGh9rN4BL9/brEKAIDwjhbXFiz3djfYQkWnFozg9nv6xis+Zu+YOKwM
            5qdP71q5pH5M5yrb33hKOftz/Tfo7hpC9uJtzNoYoRxkuBv6wMM2wUbageoNISmD
            vWai9hcMO3pnPQo0i2NuAApq+A==
            -----END AGE ENCRYPTED FILE-----""";
    /** The first 20 hexadecimal digits of {@code tr -d '[:space:]' | sha256sum} over {@link #SEALED}. */
    public static final String SEALED_ID = "8e09e6ec10bad932bc43";

    private final AgeIdentity identity = new AgeIdentity(KEY);

    @Test
    void itsRecipientIsTheOneAgeDerives_andWhatAgeEncryptedToItOpens() {
        assertThat(identity.recipient()).isEqualTo(RECIPIENT);
        assertThat(new String(identity.openArmored(SEALED).orElseThrow(), StandardCharsets.UTF_8))
                .startsWith("{\"accounts\":{\"acme\":").endsWith("}}}");
    }

    @Test
    void aTextChangedOrCutAnywhereOrToAnotherKeyIsNothing() {
        byte[] file = Base64.getMimeDecoder().decode(SEALED.substring(SEALED.indexOf('\n'), SEALED.lastIndexOf('\n')));
        for (int i = 0; i < file.length; i++) {
            byte[] changed = file.clone();
            changed[i] ^= 1;
            assertThat(identity.openArmored(armored(changed))).as("byte %d", i).isEmpty();
            assertThat(identity.openArmored(armored(java.util.Arrays.copyOf(file, i)))).as("cut at %d", i).isEmpty();
        }
        assertThat(identity.openArmored(armored(file))).isPresent();
        assertThat(new AgeIdentity(new byte[32]).openArmored(SEALED)).isEmpty();
        assertThat(identity.openArmored("not an age text")).isEmpty();
        assertThat(identity.openArmored(null)).isEmpty();
    }

    private static String armored(byte[] file) {
        return "-----BEGIN AGE ENCRYPTED FILE-----\n" + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(file)
                + "\n-----END AGE ENCRYPTED FILE-----";
    }
}
