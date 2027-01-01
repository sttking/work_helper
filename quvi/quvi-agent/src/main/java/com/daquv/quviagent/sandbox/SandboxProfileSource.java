package com.daquv.quviagent.sandbox;

import java.util.Optional;

/** 대화가 고른 샌드박스 프로필을 말한다 — 고른 것이 없거나 그 프로필이 지워졌으면 비어 있고, 그때 컨테이너는 배포의 기본 이미지로 뜬다. */
public interface SandboxProfileSource {

    SandboxProfileSource NONE = sessionId -> Optional.empty();

    Optional<SandboxProfile> profileOf(String sessionId);

    /** 대화가 지워졌다 — 그 대화의 고름을 놓는다. */
    default void forget(String sessionId) {
    }
}
