package com.daquv.quvi.agent.tool.dto;

import java.util.List;

/**
 * {@code skipped} 는 invert 모드에서만 채워진다 — 이름을 대지 않은 나머지 중 INCLUDED/EXCLUDED 가 아닌
 * 컬럼(DEPRECATED)은 전환 대상이 될 수 없어 빠지는데, 그 사실을 조용히 삼키면 agent 는
 * "나머지 전부" 가 됐다고 믿는다.
 */
public record SetColumnVisibilityData(
        String message,
        String tableName,
        String visibility,
        int changed,
        int unchanged,
        List<String> targets,
        List<String> skipped) {}
