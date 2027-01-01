package com.daquv.quvi.config.bootstrap;

import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * 어느 context 행이 제품 소유인가 — 기동이 매번 표준값으로 덮어쓰므로 운영자의 생성·수정·삭제를 받지 않는 행.
 *
 * <ul>
 *   <li>prompt: description 이 {@code seed} 로 시작하는 행(대소문자 무시). 이름은 같고 description 만 다른
 *       운영자 행을 node 에 배선하면 그 배포만의 prompt 가 된다.</li>
 *   <li>tool·response format: seed manifest 에 있는 이름(대소문자 무시). handler·parser 코드와 묶인 계약이다.</li>
 * </ul>
 */
@Component
public class SeedOwnership {

    public static final String RESERVED_PREFIX = "seed";
    /** 역할 구분이 없는 단일 prompt. */
    public static final String SINGLE = "seed";
    public static final String SYSTEM = role("system");
    public static final String USER = role("user");

    private static final String ROLE_PREFIX = "seed - ";
    /** 예약어 이전에 단일 prompt 가 쓰던 이름. */
    private static final String LEGACY_SINGLE = "default";

    private final Set<String> tools = caseInsensitive(SeedManifest.readSeededToolNames());
    private final Set<String> formats = caseInsensitive(SeedManifest.readSeededResponseFormatNames());
    private final Set<String> formerTools = caseInsensitive(SeedManifest.readSeededFormerNames().keySet());
    private final Set<String> legacyPrompts = SeedManifest.readSeededLegacyPromptKeys();
    private final SeedPromptHistory history = SeedPromptHistory.load();

    /** {@code seed - <role>}. */
    public static String role(String role) {
        return ROLE_PREFIX + role;
    }

    public static boolean isReserved(String description) {
        return description != null
                && description.trim().toLowerCase(Locale.ROOT).startsWith(RESERVED_PREFIX);
    }

    /**
     * 예약어 이전에 같은 표준 prompt 가 쓰던 description — {@code seed} → {@code default},
     * {@code seed - X} → {@code X}. 예약어가 아니면 null.
     */
    public static String legacyDescriptionOf(String seedDescription) {
        if (SINGLE.equals(seedDescription)) return LEGACY_SINGLE;
        if (seedDescription != null && seedDescription.startsWith(ROLE_PREFIX)) {
            return seedDescription.substring(ROLE_PREFIX.length());
        }
        return null;
    }

    public boolean ownsPrompt(String description) {
        return isReserved(description);
    }

    /**
     * 옛 description 그대로 아무도 안 고친 표준 prompt 인가 — 기동이 {@code seed} 이름으로 옮기는 행이라, 그 이름이
     * 사라진 것은 운영자의 변경이 아니다. 고친 행은 운영자 행으로 남으므로 본문까지 본다.
     */
    public boolean isStockLegacyPrompt(String promptName, String description, String content) {
        return legacyPrompts.contains(promptName + "\n" + description)
                && history.isStock(promptName, description, content);
    }

    public boolean ownsTool(String toolName) {
        return toolName != null && tools.contains(toolName);
    }

    /** 기동이 지금 이름으로 바꾸는 도구의 옛 이름인가 — 그 이름의 행이 사라진 것은 운영자의 변경이 아니다. */
    public boolean ownsFormerTool(String toolName) {
        return toolName != null && formerTools.contains(toolName);
    }

    public boolean ownsResponseFormat(String formatName) {
        return formatName != null && formats.contains(formatName);
    }

    private static Set<String> caseInsensitive(Collection<String> names) {
        Set<String> out = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        out.addAll(names);
        return out;
    }
}
