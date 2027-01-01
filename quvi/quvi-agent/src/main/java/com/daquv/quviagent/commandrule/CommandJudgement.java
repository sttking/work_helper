package com.daquv.quviagent.commandrule;

import java.util.List;
import java.util.stream.Stream;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 호출 하나의 판정. {@code auto} 이면 {@code reasons} 는 비고 {@code autoBecause} 가 있다; {@code ask} 이면 그 반대다.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CommandJudgement(Verdict verdict, List<VerdictReason> reasons, AutoBecause autoBecause) {

    public CommandJudgement {
        reasons = List.copyOf(reasons);
    }

    public enum Verdict {
        AUTO("auto"),
        ASK("ask");

        private final String wire;

        Verdict(String wire) {
            this.wire = wire;
        }

        @JsonValue
        public String wire() {
            return wire;
        }
    }

    public enum AutoBecause {
        READ_ONLY("read-only"),
        INTERNAL("internal"),
        REMEMBERED("remembered");

        private final String wire;

        AutoBecause(String wire) {
            this.wire = wire;
        }

        @JsonValue
        public String wire() {
            return wire;
        }
    }

    /** 물은 이유의 종류들, 겹치지 않게 나온 차례로 — 묻지 않았으면 비어 있다. */
    public List<String> askKinds() {
        return reasons.stream()
                .flatMap(r -> Stream.concat(Stream.of(r.kind() == null ? AskKind.OTHER : r.kind()), r.alsoKinds().stream()))
                .map(AskKind::wire).distinct().toList();
    }

    static CommandJudgement ask(List<VerdictReason> reasons) {
        return new CommandJudgement(Verdict.ASK, reasons, null);
    }

    static CommandJudgement auto(AutoBecause because) {
        return new CommandJudgement(Verdict.AUTO, List.of(), because);
    }
}
