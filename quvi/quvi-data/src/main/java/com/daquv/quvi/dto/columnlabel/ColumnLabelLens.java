package com.daquv.quvi.dto.columnlabel;

import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Column label 화면이 거르는 갈래 — 저장된 상태 넷에서 ACTIVE 만 둘로 가른다. 게이트가 얼린 것(확정자가 {@code auto-gate})과
 * 사람이 정한 것은 할 일이 달라서다: 앞쪽은 훑어보고 틀린 것을 내리고, 뒤쪽은 사람이 정한 그대로 둔다.
 * 사람 쪽은 답에 쓸 행을 고르는 순서({@code ColumnLabel.PRECEDENCE})와 같이 판정한다 — 확정자가 빈 옛 ACTIVE 행은 어느 쪽에도
 * 들지 않고, 둘을 함께 고른 ACTIVE 에만 든다.
 */
public enum ColumnLabelLens {
    AUTO_GATE,
    MANUAL,
    PENDING,
    REJECTED,
    DEACTIVE;

    public static final Set<ColumnLabelLens> ALL = EnumSet.allOf(ColumnLabelLens.class);

    /** 렌즈가 저장된 상태 하나와 같으면 그 상태. ACTIVE 의 두 갈래는 비어 있다. */
    public Optional<PromptStatus> plainStatus() {
        return switch (this) {
            case PENDING -> Optional.of(PromptStatus.PENDING);
            case REJECTED -> Optional.of(PromptStatus.REJECTED);
            case DEACTIVE -> Optional.of(PromptStatus.DEACTIVE);
            case AUTO_GATE, MANUAL -> Optional.empty();
        };
    }

    public static Optional<ColumnLabelLens> of(PromptStatus status) {
        return Arrays.stream(values()).filter(l -> l.plainStatus().equals(Optional.ofNullable(status))).findFirst();
    }

    /**
     * 쉼표로 이은 값 — {@code ACTIVE} 는 두 갈래 모두다. 비었거나 {@code ALL} 이면 전부(거르지 않음).
     * 모르는 값은 던진다: 조용히 버리면 손으로 고친 주소가 다른 목록을 보여준다.
     */
    public static Set<ColumnLabelLens> parse(String raw) {
        Set<ColumnLabelLens> lenses = EnumSet.noneOf(ColumnLabelLens.class);
        if (raw == null || raw.isBlank()) return ALL;
        for (String token : raw.split(",")) {
            String v = token.strip().toUpperCase(Locale.ROOT);
            if (v.isEmpty()) continue;
            switch (v) {
                case "ALL" -> lenses.addAll(ALL);
                case "ACTIVE" -> {
                    lenses.add(AUTO_GATE);
                    lenses.add(MANUAL);
                }
                default -> {
                    try {
                        lenses.add(valueOf(v));
                    } catch (IllegalArgumentException e) {
                        throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Unknown Column Label status: " + token);
                    }
                }
            }
        }
        return lenses.isEmpty() ? ALL : lenses;
    }
}
