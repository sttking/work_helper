package com.daquv.quviagent.apps;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * 앱 하나의 파일 묶음을 글로 — 해시는 파일 바이트에서 나오고 같은 내용이면 같다. 경로는 번들 루트 기준이다.
 *
 * <p>불변식: 파일은 모두 글(엄격한 UTF-8, NUL 없음)이다 — 바이너리·base64 를 두지 않는 규칙을 이 한 곳에서 지킨다. 해시 규칙은
 * {@code quring-web} 의 {@code AppBundle#hashOf} 와 바이트까지 같아야 한다(두 쪽이 같은 번들에 같은 주소를 내도록 코드를 공유하지 않고
 * 계약 스키마에 적었다).
 */
record Bundle(String hash, Map<String, String> files, long totalBytes) {

    static final String MANIFEST = "manifest.json";
    static final String KIT_DIR = "_kit";

    private static final Pattern SEGMENT = Pattern.compile("[A-Za-z0-9._-]+");
    private static final int MAX_PATH_CHARS = 255;

    /** @throws AppRejectedException 경로·크기·개수·글이 아닌 내용 중 하나라도 어긋날 때 */
    static Bundle of(Map<String, byte[]> raw, AppLimits limits) {
        if (!raw.containsKey(MANIFEST)) {
            throw new AppRejectedException("no " + MANIFEST);
        }
        if (raw.size() > limits.maxFiles()) {
            throw new AppRejectedException("more than " + limits.maxFiles() + " files");
        }
        Map<String, String> text = new LinkedHashMap<>();
        long total = 0;
        for (Map.Entry<String, byte[]> file : new TreeMap<>(raw).entrySet()) {
            String path = file.getKey();
            requirePath(path);
            byte[] bytes = file.getValue();
            if (bytes.length > limits.maxFileBytes()) {
                throw new AppRejectedException(path + " is larger than " + limits.maxFileBytes() + " bytes");
            }
            total += bytes.length;
            if (total > limits.maxBundleBytes()) {
                throw new AppRejectedException("files together are larger than " + limits.maxBundleBytes() + " bytes");
            }
            text.put(path, decodeText(path, bytes));
        }
        return new Bundle(hashOf(raw), Map.copyOf(text), total);
    }

    /** 읽은 글에서 해시를 다시 계산한다 — 저장소가 글을 그대로 돌려주는지 보는 데 쓴다. */
    static String hashOfText(Map<String, String> files) {
        Map<String, byte[]> bytes = new TreeMap<>();
        files.forEach((path, content) -> bytes.put(path, content.getBytes(StandardCharsets.UTF_8)));
        return hashOf(bytes);
    }

    static String hashOf(Map<String, byte[]> files) {
        MessageDigest digest = sha256();
        for (Map.Entry<String, byte[]> file : new TreeMap<>(files).entrySet()) {
            byte[] path = file.getKey().getBytes(StandardCharsets.UTF_8);
            digest.update(Integer.toString(path.length).getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(path);
            digest.update(Integer.toString(file.getValue().length).getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(file.getValue());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    /** 사람이 쓴 글(API 본문)을 해시가 보는 바이트로 — 짝 없는 서로게이트처럼 UTF-8 로 못 쓰는 글자는 거절한다. */
    static byte[] encodeText(String path, String content) {
        try {
            ByteBuffer out = StandardCharsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(content));
            byte[] bytes = new byte[out.remaining()];
            out.get(bytes);
            return bytes;
        } catch (CharacterCodingException e) {
            throw new AppRejectedException(path + " is not valid text");
        }
    }

    private static String decodeText(String path, byte[] bytes) {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new AppRejectedException(path + " is not text (binary files are not stored)");
        }
        if (text.indexOf('\0') >= 0) {
            throw new AppRejectedException(path + " is not text (binary files are not stored)");
        }
        return text;
    }

    private static void requirePath(String path) {
        if (path.isEmpty() || path.length() > MAX_PATH_CHARS) {
            throw new AppRejectedException("a file path is empty or longer than " + MAX_PATH_CHARS + " characters");
        }
        for (String segment : path.split("/", -1)) {
            if (!SEGMENT.matcher(segment).matches() || segment.equals(".") || segment.equals("..")) {
                throw new AppRejectedException("file path '" + path + "' is not a plain relative path");
            }
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
