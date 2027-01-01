package com.daquv.quviagent.session;

import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

import com.daquv.quviagent.adapter.OrchestratorAdapter;

/**
 * 이 배포가 가진 오케스트레이터 어댑터들 — 이름은 계약의 것({@code native|codex|claude})이고 세션 기록에는 어댑터의 id 가 적힌다.
 * 어느 것이 지금 설 수 있는가는 {@code standing} 이 말한다. 기본은 설 수 있는 것 가운데 배포가 정한 이름이고, 그것이 서지 못하면
 * 설 수 있는 첫 것이다.
 */
final class OrchestratorAdapters {

    private final List<OrchestratorAdapter> all;
    private final String defaultName;
    private final Predicate<OrchestratorAdapter> standing;

    OrchestratorAdapters(List<OrchestratorAdapter> all, String defaultName, Predicate<OrchestratorAdapter> standing) {
        if (all == null || all.isEmpty()) {
            throw new IllegalArgumentException("어댑터가 하나는 있어야 한다");
        }
        this.all = List.copyOf(all);
        this.defaultName = defaultName == null || defaultName.isBlank() ? "native" : defaultName;
        this.standing = standing == null ? a -> true : standing;
    }

    static OrchestratorAdapters of(OrchestratorAdapter only) {
        return new OrchestratorAdapters(List.of(only), SessionCapabilities.wireAdapter(only.id()), a -> true);
    }

    /** 계약의 이름이나 세션 기록의 id 로 찾는다 — 서 있는지는 따지지 않는다. */
    Optional<OrchestratorAdapter> find(String name) {
        if (name == null) {
            return Optional.empty();
        }
        return all.stream().filter(a -> a.id().equals(name) || SessionCapabilities.wireAdapter(a.id()).equals(name))
                .findFirst();
    }

    boolean stands(OrchestratorAdapter adapter) {
        return standing.test(adapter);
    }

    /** 지금 설 수 있는 것 — 광고하는 목록이다. */
    List<OrchestratorAdapter> available() {
        return all.stream().filter(standing).toList();
    }

    /** 배포의 기본 — 서지 못하면 설 수 있는 첫 것, 하나도 없으면 비어 있다. */
    Optional<OrchestratorAdapter> defaultAdapter() {
        List<OrchestratorAdapter> available = available();
        return available.stream().filter(a -> SessionCapabilities.wireAdapter(a.id()).equals(defaultName)).findFirst()
                .or(() -> available.stream().findFirst());
    }

    /** 광고에 쓰는 어댑터 — 기본, 없으면 등록된 첫 것. */
    OrchestratorAdapter advertised() {
        return defaultAdapter().orElse(all.get(0));
    }
}
