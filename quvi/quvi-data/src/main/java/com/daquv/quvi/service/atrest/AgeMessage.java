package com.daquv.quvi.service.atrest;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.spec.NamedParameterSpec;
import java.security.spec.XECPrivateKeySpec;
import java.security.spec.XECPublicKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

/**
 * 아스키 아머 age 메시지(age-encryption.org/v1)를 X25519 수신자 키로 푸는 읽기 전용 구현 — 봉인은 바깥(age 도구)이 한다.
 * JDK 의 XDH·ChaCha20-Poly1305·HMAC 만 쓴다. 푼 바이트는 호출자가 다룬다: 이 클래스는 로그에도 예외에도 싣지 않는다.
 *
 * <p>계약: 여는 데 실패한 모든 까닭은 {@link Unreadable} 하나로 나간다 — 어느 단계에서 실패했는지가 값에 대해 말하지 않게.
 */
public final class AgeMessage {

    private static final String BEGIN = "-----BEGIN AGE ENCRYPTED FILE-----";
    private static final String END = "-----END AGE ENCRYPTED FILE-----";
    private static final String VERSION_LINE = "age-encryption.org/v1";
    private static final String X25519 = "X25519";
    private static final int CHUNK = 64 * 1024;
    private static final int TAG = 16;
    private static final String BECH32 = "qpzry9x8gf2tvdw0s3jn54khce6mua7l";

    private AgeMessage() {
    }

    /** 한 겹으로 들어오는 실패 — 메시지는 값을 싣지 않는다. */
    public static final class Unreadable extends Exception {
        Unreadable(String message) {
            super(message);
        }
    }

    /** 값이 아스키 아머 age 메시지의 모양인가 — 열어 보지 않는다. */
    public static boolean looksArmored(String value) {
        return value != null && value.strip().startsWith(BEGIN);
    }

    /** 봉인된 값의 크기(바이트) — 카드가 값 대신 보이는 숫자. */
    public static int size(String armored) {
        return armored.strip().getBytes(StandardCharsets.UTF_8).length;
    }

    /** {@code AGE-SECRET-KEY-1…} 한 줄 → X25519 개인 스칼라 32바이트. */
    public static byte[] parseIdentity(String identity) {
        Bech32 decoded = Bech32.decode(identity == null ? "" : identity.strip());
        if (!"age-secret-key-".equals(decoded.hrp) || decoded.data.length != 32) {
            throw new IllegalArgumentException("not an age X25519 identity (AGE-SECRET-KEY-1…)");
        }
        return decoded.data;
    }

    /** 개인 스칼라에서 수신자 공개키({@code age1…}) — control-plane 에 알려 주는 값이다. */
    public static String recipientOf(byte[] scalar) {
        try {
            return Bech32.encode("age", publicKey(scalar));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("X25519 is unavailable in this JVM", e);
        }
    }

    /**
     * @param identities 열어 볼 개인 스칼라들 — 지금 키 다음 옛 키. 어느 것으로 열렸는지는 알리지 않는다
     * @return 푼 바이트(호출자가 쓰고 지운다)
     */
    public static byte[] decrypt(String armored, List<byte[]> identities) throws Unreadable {
        byte[] binary = unarmor(armored);
        int headerEnd = indexOf(binary, "\n--- ");
        if (headerEnd < 0) {
            throw new Unreadable("no header");
        }
        int macLineEnd = indexOf(binary, "\n", headerEnd + 1);
        if (macLineEnd < 0) {
            throw new Unreadable("no header");
        }
        String header = new String(binary, 0, headerEnd + 1, StandardCharsets.UTF_8);
        String macLine = new String(binary, headerEnd + 1, macLineEnd - headerEnd - 1, StandardCharsets.UTF_8);
        byte[] macInput = Arrays.copyOfRange(binary, 0, headerEnd + 1 + 3);
        byte[] expectedMac = base64NoPad(macLine.substring("--- ".length()));
        byte[] payload = Arrays.copyOfRange(binary, macLineEnd + 1, binary.length);

        List<Stanza> stanzas = parseStanzas(header);
        for (Stanza stanza : stanzas) {
            if (!X25519.equals(stanza.args.isEmpty() ? "" : stanza.args.get(0)) || stanza.args.size() != 2) {
                continue;
            }
            for (byte[] identity : identities) {
                byte[] fileKey = unwrap(stanza, identity);
                if (fileKey == null) {
                    continue;
                }
                byte[] mac = hmac(hkdf(fileKey, new byte[0], "header"), macInput);
                if (!MessageDigest.isEqual(mac, expectedMac)) {
                    throw new Unreadable("header mac");
                }
                return openPayload(fileKey, payload);
            }
        }
        throw new Unreadable("no recipient matches");
    }

    // ── 수신자 한 겹 풀기: X25519 → HKDF → ChaCha20-Poly1305 ──

    private static byte[] unwrap(Stanza stanza, byte[] identity) throws Unreadable {
        try {
            byte[] share = base64NoPad(stanza.args.get(1));
            if (share.length != 32) {
                return null;
            }
            byte[] shared = agree(identity, share);
            byte[] salt = concat(share, publicKey(identity));
            byte[] wrapKey = hkdf(shared, salt, "age-encryption.org/v1/X25519");
            return open(wrapKey, new byte[12], stanza.body, 16);
        } catch (GeneralSecurityException e) {
            return null;
        } catch (IllegalArgumentException e) {
            throw new Unreadable("bad stanza");
        }
    }

    // 비밀번호 하나를 싣는 메시지라 STREAM 의 첫 조각이 곧 끝 조각이다 — 여러 조각은 값이 아니라 파일이므로 받지 않는다.
    private static byte[] openPayload(byte[] fileKey, byte[] payload) throws Unreadable {
        if (payload.length < 16 + TAG || payload.length > 16 + CHUNK + TAG) {
            throw new Unreadable("payload size");
        }
        byte[] key = hkdf(fileKey, Arrays.copyOf(payload, 16), "payload");
        byte[] nonce = new byte[12];
        nonce[11] = 1;
        try {
            byte[] plain = open(key, nonce, Arrays.copyOfRange(payload, 16, payload.length), payload.length - 16 - TAG);
            if (plain == null) {
                throw new Unreadable("payload");
            }
            return plain;
        } catch (GeneralSecurityException e) {
            throw new Unreadable("payload");
        }
    }

    private static byte[] open(byte[] key, byte[] nonce, byte[] sealed, int plainLength)
            throws Unreadable, GeneralSecurityException {
        if (sealed.length != plainLength + TAG) {
            throw new Unreadable("bad length");
        }
        Cipher cipher = Cipher.getInstance("ChaCha20-Poly1305");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "ChaCha20"), new IvParameterSpec(nonce));
        try {
            return cipher.doFinal(sealed);
        } catch (GeneralSecurityException e) {
            return null;
        }
    }

    // ── X25519 ──

    private static byte[] agree(byte[] scalar, byte[] peer) throws GeneralSecurityException, Unreadable {
        KeyFactory factory = KeyFactory.getInstance("XDH");
        KeyAgreement agreement = KeyAgreement.getInstance("XDH");
        agreement.init(factory.generatePrivate(new XECPrivateKeySpec(NamedParameterSpec.X25519, scalar)));
        agreement.doPhase(factory.generatePublic(new XECPublicKeySpec(NamedParameterSpec.X25519, uOf(peer))), true);
        byte[] shared = agreement.generateSecret();
        if (MessageDigest.isEqual(shared, new byte[shared.length])) {
            throw new Unreadable("low order point");
        }
        return shared;
    }

    // 공개키 = 개인 스칼라 × 밑점(u=9) — JDK 에 개인키에서 공개키를 내는 길이 없어 같은 합의로 구한다.
    private static byte[] publicKey(byte[] scalar) throws GeneralSecurityException {
        try {
            byte[] base = new byte[32];
            base[0] = 9;
            return agree(scalar, base);
        } catch (Unreadable e) {
            throw new GeneralSecurityException("identity", e);
        }
    }

    // u 좌표는 little-endian 이고 상위 비트 하나는 버린다(RFC 7748).
    private static BigInteger uOf(byte[] littleEndian) {
        byte[] be = new byte[littleEndian.length];
        for (int i = 0; i < be.length; i++) {
            be[i] = littleEndian[be.length - 1 - i];
        }
        be[0] &= 0x7f;
        return new BigInteger(1, be);
    }

    // ── HKDF-SHA256 (출력 32바이트 한 블록) ──

    private static byte[] hkdf(byte[] ikm, byte[] salt, String info) {
        byte[] prk = hmac(salt.length == 0 ? new byte[32] : salt, ikm);
        byte[] infoBytes = info.getBytes(StandardCharsets.US_ASCII);
        return hmac(prk, concat(infoBytes, new byte[] {1}));
    }

    private static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is unavailable in this JVM", e);
        }
    }

    // ── 아머와 머리 읽기 ──

    private static byte[] unarmor(String armored) throws Unreadable {
        String text = armored == null ? "" : armored.strip();
        if (!text.startsWith(BEGIN) || !text.endsWith(END)) {
            throw new Unreadable("not armored");
        }
        String body = text.substring(BEGIN.length(), text.length() - END.length()).replaceAll("\\s+", "");
        try {
            return Base64.getDecoder().decode(body);
        } catch (IllegalArgumentException e) {
            throw new Unreadable("bad armor");
        }
    }

    private record Stanza(List<String> args, byte[] body) {
    }

    private static List<Stanza> parseStanzas(String header) throws Unreadable {
        String[] lines = header.split("\n", -1);
        if (lines.length == 0 || !VERSION_LINE.equals(lines[0])) {
            throw new Unreadable("not age v1");
        }
        List<Stanza> out = new ArrayList<>();
        int i = 1;
        while (i < lines.length && lines[i].startsWith("-> ")) {
            List<String> args = List.of(lines[i].substring(3).split(" "));
            StringBuilder body = new StringBuilder();
            i++;
            while (i < lines.length && !lines[i].startsWith("-> ") && !lines[i].startsWith("---")) {
                body.append(lines[i]);
                boolean finalLine = lines[i].length() < 64;
                i++;
                if (finalLine) {
                    break;
                }
            }
            try {
                out.add(new Stanza(args, base64NoPad(body.toString())));
            } catch (IllegalArgumentException e) {
                throw new Unreadable("bad stanza");
            }
        }
        return out;
    }

    private static byte[] base64NoPad(String text) {
        return Base64.getDecoder().decode(text);
    }

    private static int indexOf(byte[] haystack, String needle) {
        return indexOf(haystack, needle, 0);
    }

    private static int indexOf(byte[] haystack, String needle, int from) {
        byte[] n = needle.getBytes(StandardCharsets.US_ASCII);
        outer:
        for (int i = from; i <= haystack.length - n.length; i++) {
            for (int j = 0; j < n.length; j++) {
                if (haystack[i + j] != n[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    // ── Bech32 (BIP-173) — 개인키 줄과 수신자 공개키의 글자꼴 ──

    private record Bech32(String hrp, byte[] data) {

        static Bech32 decode(String text) {
            String lower = text.toLowerCase(Locale.ROOT);
            if (!text.equals(lower) && !text.equals(text.toUpperCase(Locale.ROOT))) {
                throw new IllegalArgumentException("mixed case");
            }
            int sep = lower.lastIndexOf('1');
            if (sep < 1 || sep + 7 > lower.length()) {
                throw new IllegalArgumentException("not bech32");
            }
            String hrp = lower.substring(0, sep);
            int[] values = new int[lower.length() - sep - 1];
            for (int i = 0; i < values.length; i++) {
                int v = BECH32.indexOf(lower.charAt(sep + 1 + i));
                if (v < 0) {
                    throw new IllegalArgumentException("not bech32");
                }
                values[i] = v;
            }
            if (polymod(concatInts(expand(hrp), values)) != 1) {
                throw new IllegalArgumentException("bad checksum");
            }
            int[] payload = Arrays.copyOf(values, values.length - 6);
            return new Bech32(hrp, convert(payload, 5, 8, false));
        }

        static String encode(String hrp, byte[] data) {
            int[] values = toInts(convert(toInts(data), 8, 5, true));
            int[] checksumInput = concatInts(concatInts(expand(hrp), values), new int[6]);
            int mod = polymod(checksumInput) ^ 1;
            StringBuilder sb = new StringBuilder(hrp).append('1');
            for (int v : values) {
                sb.append(BECH32.charAt(v));
            }
            for (int i = 0; i < 6; i++) {
                sb.append(BECH32.charAt((mod >>> (5 * (5 - i))) & 31));
            }
            return sb.toString();
        }

        private static int[] expand(String hrp) {
            int[] out = new int[hrp.length() * 2 + 1];
            for (int i = 0; i < hrp.length(); i++) {
                out[i] = hrp.charAt(i) >> 5;
                out[hrp.length() + 1 + i] = hrp.charAt(i) & 31;
            }
            return out;
        }

        private static int polymod(int[] values) {
            int[] gen = {0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3};
            int chk = 1;
            for (int v : values) {
                int top = chk >>> 25;
                chk = ((chk & 0x1ffffff) << 5) ^ v;
                for (int i = 0; i < 5; i++) {
                    if (((top >>> i) & 1) != 0) {
                        chk ^= gen[i];
                    }
                }
            }
            return chk;
        }

        private static int[] concatInts(int[] a, int[] b) {
            int[] out = Arrays.copyOf(a, a.length + b.length);
            System.arraycopy(b, 0, out, a.length, b.length);
            return out;
        }

        private static int[] toInts(byte[] bytes) {
            int[] out = new int[bytes.length];
            for (int i = 0; i < out.length; i++) {
                out[i] = bytes[i] & 0xff;
            }
            return out;
        }

        private static byte[] convert(int[] in, int from, int to, boolean pad) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            int acc = 0;
            int bits = 0;
            for (int v : in) {
                acc = (acc << from) | v;
                bits += from;
                while (bits >= to) {
                    bits -= to;
                    out.write((acc >>> bits) & ((1 << to) - 1));
                }
                acc &= (1 << bits) - 1;
            }
            if (pad && bits > 0) {
                out.write((acc << (to - bits)) & ((1 << to) - 1));
            } else if (!pad && (bits >= from || acc != 0)) {
                throw new IllegalArgumentException("bad padding");
            }
            return out.toByteArray();
        }
    }
}
