package com.daquv.quviagent.adapter;

/** 샌드박스 단계. 자체 루프만 0 에서 돈다. 배포 설정과 계약에서는 {@link #wire()} 이름으로 부른다. */
public enum SandboxTier {
    TIER_0("none"), TIER_1("container"), TIER_2("pod");

    private final String wire;

    SandboxTier(String wire) {
        this.wire = wire;
    }

    /** {@code none|container|pod} — 설정 값이자 {@code GET /api/capabilities} 의 {@code sandbox.tier}. */
    public String wire() {
        return wire;
    }

    public static SandboxTier ofWire(String value) {
        for (SandboxTier tier : values()) {
            if (tier.wire.equals(value)) {
                return tier;
            }
        }
        throw new IllegalArgumentException("sandbox tier 는 none|container|pod 이다: " + value);
    }
}
