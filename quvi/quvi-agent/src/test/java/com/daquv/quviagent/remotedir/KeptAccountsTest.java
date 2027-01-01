package com.daquv.quviagent.remotedir;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

/**
 * incident — 2026-12-31: a wrong passphrase ended a test JVM with "Java heap space", about one in 1,600 on a real key. A private key
 * that does not open is answered as one that does not open, also when JSch reads a length in it that no heap can give.
 */
class KeptAccountsTest {

    // The head of an RSA private key — SEQUENCE, version 0, then a modulus said to be 2,147,483,647 bytes long.
    private static final byte[] HUGE_MODULUS = HexFormat.of().parseHex("300d" + "020100" + "02847fffffff" + "0000000000");

    @Test
    void aWrongPassphraseThatDecryptsToAHugeLengthDoesNotOpenTheKey() throws Exception {
        assertThat(KeptAccounts.opens(encrypted(HUGE_MODULUS, "wrong"), "wrong")).isFalse();
    }

    @Test
    void aDamagedKeyWithoutAPassphraseThatSaysAHugeLengthDoesNotOpen() {
        assertThat(KeptAccounts.opens(pem("", HUGE_MODULUS), null)).isFalse();
    }

    // What decrypts to exactly these bytes with this passphrase, in the form ssh-keygen -m PEM writes.
    private static String encrypted(byte[] plain, String passphrase) throws Exception {
        byte[] iv = HexFormat.of().parseHex("0123456789abcdef");
        MessageDigest md5 = MessageDigest.getInstance("MD5");
        md5.update(passphrase.getBytes(StandardCharsets.UTF_8));
        byte[] first = md5.digest(iv);
        md5.update(first);
        md5.update(passphrase.getBytes(StandardCharsets.UTF_8));
        byte[] key = Arrays.copyOf(first, 24);
        System.arraycopy(md5.digest(iv), 0, key, first.length, 8);
        Cipher cipher = Cipher.getInstance("DESede/CBC/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "DESede"), new IvParameterSpec(iv));
        return pem("Proc-Type: 4,ENCRYPTED\nDEK-Info: DES-EDE3-CBC," + HexFormat.of().withUpperCase().formatHex(iv) + "\n\n",
                cipher.doFinal(plain));
    }

    private static String pem(String headers, byte[] body) {
        return "-----BEGIN RSA PRIVATE KEY-----\n" + headers + Base64.getEncoder().encodeToString(body)
                + "\n-----END RSA PRIVATE KEY-----\n";
    }
}
