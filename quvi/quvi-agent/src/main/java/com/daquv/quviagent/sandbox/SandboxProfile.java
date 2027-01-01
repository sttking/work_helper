package com.daquv.quviagent.sandbox;

import java.util.Map;

/**
 * System Admin 이 등록한 샌드박스 환경 하나 — 컨테이너를 어느 이미지로 띄우는가와 그 컨테이너가 받는 환경변수.
 *
 * <p>계약: {@code env} 는 컨테이너를 만들 때마다 들어가고, {@code mirrorEnv} 는 배포가 패키지 미러를 줄 때만 들어가며 값의 {@code {mirror}}
 * 가 미러 주소(끝 슬래시 없음)로, {@code {mirrorHost}} 가 그 호스트로 바뀐다. 둘 다 평문으로 저장되고 컨테이너 안에서 읽힌다 — 비밀을 두지 않는다.
 */
public record SandboxProfile(String id, String name, String description, String image, Map<String, String> env,
                             Map<String, String> mirrorEnv) {

    public SandboxProfile {
        description = description == null ? "" : description;
        env = env == null ? Map.of() : Map.copyOf(new java.util.TreeMap<>(env));
        mirrorEnv = mirrorEnv == null ? Map.of() : Map.copyOf(new java.util.TreeMap<>(mirrorEnv));
    }
}
