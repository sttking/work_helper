package com.daquv.quviagent.credential;

import com.daquv.quviagent.adapter.CredentialSource;

/** 오케스트레이터마다의 자격 출처 — 어댑터의 id 로 자기 것을 건네고, 자격을 쓰지 않는 어댑터에는 줄 것이 없다. */
public record OrchestratorCredentials(CredentialSource claude, CredentialSource codex) {

    public CredentialSource forAdapter(String adapterId) {
        return switch (adapterId) {
            case "claude" -> claude;
            case "codex" -> codex;
            default -> CredentialSource.none();
        };
    }

    /** 이 오케스트레이터가 쓸 자격이 지금 있는가 — 자격을 쓰지 않는 것은 늘 참이다. */
    public boolean standing(String adapterId) {
        return switch (adapterId) {
            case "claude", "codex" -> forAdapter(adapterId).standing();
            default -> true;
        };
    }

    /** {@code account} 가 지금 이 오케스트레이터의 대화를 돌릴 수 있는가. */
    public boolean canRun(String adapterId, String account) {
        return forAdapter(adapterId).canRun(account);
    }

    /** 한도로 멈춘 이 오케스트레이터의 대화를 다른 계정에서 이어 갈 수 있는가. */
    public boolean canContinue(String adapterId, String stoppedAccount) {
        return forAdapter(adapterId).canContinue(stoppedAccount);
    }
}
