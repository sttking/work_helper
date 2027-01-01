package com.daquv.quviagent.commandrule;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 호출을 묻는 이유 하나 — 그것을 부른 명령의 부분, 사람이 읽는 말, 출처. {@code kind} 는 서버의 기록에만 쓰고 앱에 보내지 않는다; 아직 정하지
 * 않았으면 null. {@code alsoKinds} 는 이 이유 하나가 대신 말하는 다른 이유들의 종류다 — 기록에는 그것도 남는다.
 */
public record VerdictReason(String part, String why, Source source, @JsonIgnore AskKind kind,
                            @JsonIgnore List<AskKind> alsoKinds) {

    public VerdictReason(String part, String why, Source source, AskKind kind) {
        this(part, why, source, kind, List.of());
    }

    public VerdictReason(String part, String why, Source source) {
        this(part, why, source, source == Source.ALWAYS_ASK ? AskKind.ALWAYS_ASK : null);
    }

    public enum Source {
        BASE("base"),
        ALWAYS_ASK("always-ask");

        private final String wire;

        Source(String wire) {
            this.wire = wire;
        }

        @JsonValue
        public String wire() {
            return wire;
        }
    }

    static VerdictReason base(String part, String why) {
        return new VerdictReason(part, why, Source.BASE);
    }

    VerdictReason withWhy(String why) {
        return new VerdictReason(part, why, source, kind, alsoKinds);
    }

    /** 안쪽 규칙이 이미 정한 종류는 그대로 둔다. */
    VerdictReason orKind(AskKind k) {
        return kind != null ? this : new VerdictReason(part, why, source, k, alsoKinds);
    }
}
