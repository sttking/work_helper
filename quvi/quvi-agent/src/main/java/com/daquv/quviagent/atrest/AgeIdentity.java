package com.daquv.quviagent.atrest;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.spec.NamedParameterSpec;
import java.security.spec.XECPrivateKeySpec;
import java.security.spec.XECPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * An age v1 X25519 identity (age-encryption.org/v1): its recipient, and opening what was encrypted to it. Read only — nothing here
 * encrypts, and other kinds of recipient are skipped.
 *
 * <p>Contract: a file that is not to this identity, cut or changed anywhere is empty, without saying which. The opened bytes are a
 * secret; none reaches an exception.
 */
public final class AgeIdentity {

    private static final String VERSION = "age-encryption.org/v1";
    private static final String ARMOR_HEAD = "-----BEGIN AGE ENCRYPTED FILE-----";
    private static final String ARMOR_TAIL = "-----END AGE ENCRYPTED FILE-----";
    private static final String BECH32 = "qpzry9x8gf2tvdw0s3jn54khce6mua7l";
    private static final int CHUNK = 64 * 1024 + 16;
    private static final int NONCE = 16;

    private final byte[] scalar;
    private final byte[] publicKey;

    public AgeIdentity(byte[] scalar) {
        if (scalar.length != 32) {
            throw new IllegalArgumentException("an X25519 identity is 32 bytes");
        }
        this.scalar = scalar.clone();
        byte[] base = new byte[32];
        base[0] = 9;
        try {
            this.publicKey = agree(base);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** What {@code age -r} takes. */
    public String recipient() {
        return bech32("age", publicKey);
    }

    public Optional<byte[]> openArmored(String armored) {
        String text = armored == null ? "" : armored.strip();
        if (!text.startsWith(ARMOR_HEAD) || !text.endsWith(ARMOR_TAIL)) {
            return Optional.empty();
        }
        try {
            return Optional.of(open(Base64.getMimeDecoder().decode(
                    text.substring(ARMOR_HEAD.length(), text.length() - ARMOR_TAIL.length()))));
        } catch (GeneralSecurityException | RuntimeException e) {
            return Optional.empty();
        }
    }

    private byte[] open(byte[] file) throws GeneralSecurityException {
        int at = 0;
        byte[] fileKey = null;
        String line = line(file, at);
        if (!VERSION.equals(line)) {
            throw new GeneralSecurityException("not an age file");
        }
        at += line.length() + 1;
        while (!(line = line(file, at)).startsWith("---")) {
            String[] stanza = line.split(" ");
            at += line.length() + 1;
            StringBuilder body = new StringBuilder();
            // A stanza's body is lines of 64 characters, ended by a shorter one, which may be empty.
            String part;
            do {
                part = line(file, at);
                at += part.length() + 1;
                body.append(part);
            } while (part.length() == 64);
            if (fileKey == null && stanza.length == 3 && "->".equals(stanza[0]) && "X25519".equals(stanza[1])) {
                fileKey = unwrap(Base64.getDecoder().decode(stanza[2]), Base64.getDecoder().decode(body.toString()));
            }
        }
        if (fileKey == null) {
            throw new GeneralSecurityException("not to this identity");
        }
        byte[] mac = hmac(hkdf(fileKey, new byte[32], "header"), Arrays.copyOf(file, at + 3));
        String expected = "--- " + Base64.getEncoder().withoutPadding().encodeToString(mac);
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.ISO_8859_1), line.getBytes(StandardCharsets.ISO_8859_1))) {
            throw new GeneralSecurityException("header");
        }
        at += line.length() + 1;
        byte[] key = hkdf(fileKey, Arrays.copyOfRange(file, at, at + NONCE), "payload");
        return payload(key, Arrays.copyOfRange(file, at + NONCE, file.length));
    }

    private byte[] unwrap(byte[] ephemeral, byte[] body) throws GeneralSecurityException {
        if (ephemeral.length != 32 || body.length != 32) {
            throw new GeneralSecurityException("stanza");
        }
        byte[] salt = Arrays.copyOf(ephemeral, 64);
        System.arraycopy(publicKey, 0, salt, 32, 32);
        try {
            return chacha(hkdf(agree(ephemeral), salt, VERSION + "/X25519"), new byte[12], body);
        } catch (GeneralSecurityException e) {
            return null; // another recipient's stanza
        }
    }

    // The nonce of a chunk is its number and whether it is the last, so a cut or reordered file does not open.
    private static byte[] payload(byte[] key, byte[] sealed) throws GeneralSecurityException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int chunk = 0;
        for (int from = 0; from == 0 || from < sealed.length; from += CHUNK, chunk++) {
            int to = Math.min(sealed.length, from + CHUNK);
            byte[] nonce = new byte[12];
            nonce[10] = (byte) chunk;
            nonce[9] = (byte) (chunk >>> 8);
            nonce[8] = (byte) (chunk >>> 16);
            nonce[11] = (byte) (to == sealed.length ? 1 : 0);
            out.writeBytes(chacha(key, nonce, Arrays.copyOfRange(sealed, from, to)));
        }
        return out.toByteArray();
    }

    private byte[] agree(byte[] theirs) throws GeneralSecurityException {
        KeyFactory keys = KeyFactory.getInstance("X25519");
        KeyAgreement agreement = KeyAgreement.getInstance("X25519");
        agreement.init(keys.generatePrivate(new XECPrivateKeySpec(NamedParameterSpec.X25519, scalar)));
        byte[] big = new byte[32];
        for (int i = 0; i < 32; i++) {
            big[i] = theirs[31 - i];
        }
        agreement.doPhase(keys.generatePublic(new XECPublicKeySpec(NamedParameterSpec.X25519, new BigInteger(1, big))), true);
        return agreement.generateSecret();
    }

    private static byte[] chacha(byte[] key, byte[] nonce, byte[] sealed) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("ChaCha20-Poly1305");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "ChaCha20"), new IvParameterSpec(nonce));
        return cipher.doFinal(sealed);
    }

    // HKDF-SHA256 of one block, which is every key age derives.
    private static byte[] hkdf(byte[] secret, byte[] salt, String info) throws GeneralSecurityException {
        byte[] label = info.getBytes(StandardCharsets.US_ASCII);
        byte[] last = Arrays.copyOf(label, label.length + 1);
        last[label.length] = 1;
        return hmac(hmac(salt, secret), last);
    }

    private static byte[] hmac(byte[] key, byte[] data) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    private static String line(byte[] file, int from) throws GeneralSecurityException {
        for (int i = from; i < file.length; i++) {
            if (file[i] == '\n') {
                return new String(file, from, i - from, StandardCharsets.ISO_8859_1);
            }
        }
        throw new GeneralSecurityException("cut");
    }

    private static String bech32(String name, byte[] data) {
        int[] values = new int[(data.length * 8 + 4) / 5 + 6];
        int bits = 0;
        int held = 0;
        int n = 0;
        for (byte b : data) {
            held = (held << 8 | b & 0xff) & 0xfff;
            bits += 8;
            while (bits >= 5) {
                bits -= 5;
                values[n++] = held >>> bits & 31;
            }
        }
        if (bits > 0) {
            values[n++] = held << 5 - bits & 31;
        }
        int check = 1;
        for (char c : name.toCharArray()) {
            check = polymod(check, c >>> 5);
        }
        check = polymod(check, 0);
        for (char c : name.toCharArray()) {
            check = polymod(check, c & 31);
        }
        for (int v : values) { // the last six are still zero, as the checksum wants
            check = polymod(check, v);
        }
        check ^= 1;
        StringBuilder out = new StringBuilder(name).append('1');
        for (int i = 0; i < 6; i++) {
            values[n + i] = check >>> 5 * (5 - i) & 31;
        }
        for (int v : values) {
            out.append(BECH32.charAt(v));
        }
        return out.toString();
    }

    private static int polymod(int check, int value) {
        int[] generator = {0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3};
        int top = check >>> 25;
        int next = (check & 0x1ffffff) << 5 ^ value;
        for (int i = 0; i < 5; i++) {
            if ((top >>> i & 1) == 1) {
                next ^= generator[i];
            }
        }
        return next;
    }
}
