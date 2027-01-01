package com.daquv.quviagent.sandbox;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 한 대화의 컨테이너가 어떤 환경으로 떠야 하는가 — 이미지와 프로필이 더하는 환경변수. 프로필이 없으면 배포의 기본 이미지이고 더하는 것이 없다.
 *
 * <p>계약: {@code env} 는 이미 미러 주소가 채워진 값이고, {@link #fingerprint()} 는 이미지와 env 가 같으면 같고 다르면 다르다 — 컨테이너가
 * 이 환경으로 만들어졌는지 가르는 데 쓴다(다르면 컨테이너를 바꾸고 볼륨은 둔다).
 */
record SandboxEnvironment(String profile, String image, Map<String, String> env) {

    SandboxEnvironment {
        profile = profile == null ? "" : profile;
        env = env == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(env));
    }

    static SandboxEnvironment standard(SandboxSettings settings) {
        return new SandboxEnvironment("", settings.image(), Map.of());
    }

    static SandboxEnvironment of(SandboxSettings settings, SandboxProfile profile) {
        if (profile == null) {
            return standard(settings);
        }
        Map<String, String> env = new LinkedHashMap<>(profile.env());
        String mirror = settings.packageMirror();
        if (!mirror.isEmpty()) {
            String host = ContainerArgs.hostOf(mirror);
            profile.mirrorEnv().forEach((name, template) -> env.put(name,
                    template.replace("{mirrorHost}", host).replace("{mirror}", mirror)));
        }
        return new SandboxEnvironment(profile.name(), profile.image(), env);
    }

    boolean standard() {
        return profile.isEmpty();
    }

    String fingerprint() {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(image.getBytes(StandardCharsets.UTF_8));
            new java.util.TreeMap<>(env).forEach((k, v) -> {
                sha.update((byte) 0);
                sha.update(k.getBytes(StandardCharsets.UTF_8));
                sha.update((byte) '=');
                sha.update(v.getBytes(StandardCharsets.UTF_8));
            });
            return HexFormat.of().formatHex(sha.digest(), 0, 6);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
