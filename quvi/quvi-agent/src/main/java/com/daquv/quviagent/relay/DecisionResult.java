package com.daquv.quviagent.relay;

import java.util.Map;

/**
 * 결정을 받았는가. 거절이면 {@code code} 가 계약의 오류 코드다 — 화면의 문구는 이 코드로 정한다.
 *
 * @param code 받아들였으면 null
 * @param said 결정한 사람에게 보일 까닭 — 코드만으로 말할 수 없을 때만 있다
 */
public record DecisionResult(boolean accepted, String code, Map<String, String> issued, String said) {

    public DecisionResult(boolean accepted, String code) {
        this(accepted, code, Map.of(), null);
    }

    /** 받아들였고 쓰기가 낸 값이 있다 — 그 사람의 답에만 실린다. */
    public static DecisionResult acceptedWith(Map<String, String> issued) {
        return new DecisionResult(true, null, issued == null ? Map.of() : Map.copyOf(issued), null);
    }

    @Override
    public String toString() {
        return "DecisionResult[accepted=" + accepted + ", code=" + code + ", issued=" + issued.keySet() + "]";
    }


    public static final DecisionResult ACCEPTED = new DecisionResult(true, null);
    public static final DecisionResult NOT_FOUND = new DecisionResult(false, "confirmation.notFound");
    public static final DecisionResult EXPIRED = new DecisionResult(false, "confirmation.expired");
    public static final DecisionResult USED = new DecisionResult(false, "confirmation.used");
    /** 카드의 비밀 칸이 다 차지 않았다 — 결정은 받지 않았고 카드는 그대로 기다린다. */
    public static final DecisionResult SECRETS_MISSING = new DecisionResult(false, "confirmation.secretsMissing");
    /** 카드의 form 칸이 비었거나 그 틀에 맞지 않는다 — 결정은 받지 않았고 카드는 그대로 기다린다. */
    public static final DecisionResult FORM_INVALID = new DecisionResult(false, "confirmation.formInvalid");
    /** 사람이 카드에서 바꾼 값을 받지 않는다 — 결정은 받지 않았고 카드는 그대로 기다린다. */
    static DecisionResult refused(CardEdits.Refused why) {
        return new DecisionResult(false, why.code(), Map.of(), why.getMessage());
    }

    /** 비밀 칸의 값을 받을 스레드가 이 프로세스에 없다 — 결정은 받지 않았고 카드는 그대로 기다린다. */
    public static final DecisionResult ELSEWHERE = new DecisionResult(false, "confirmation.elsewhere");
    public static final DecisionResult NOT_OWNER = new DecisionResult(false, "auth.forbidden");
}
