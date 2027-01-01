package com.daquv.quviweb.apps;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;

/** One app's files, addressed by the SHA-256 of their content. Paths are relative to the bundle root. */
public record AppBundle(AppManifest manifest, String hash, Map<String, byte[]> files) {

    /** Same files, same hash — whatever order they were read in, wherever they were read from. */
    public static String hashOf(Map<String, byte[]> files) {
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

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
