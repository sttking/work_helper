package com.daquv.quviagent.areas.settings;

import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.remotedir.ServerManagers;

/** 서버 화면의 쓰기 답을 도구의 답으로 옮긴다 — 403 은 권한, 400 의 이유는 모델이 사람에게 옮길 문장으로. */
final class ServerAreas {

    private ServerAreas() {
    }

    static Object answer(ServerManagers.Outcome<?> o) {
        if (o.forbidden()) {
            throw SettingRefusal.forbidden("only a manager of these servers may change this, and nobody sets their own switch");
        }
        if (o.reason() != null) {
            throw SettingRefusal.invalid(switch (o.reason()) {
                case ServerManagers.EMPTY -> "the value is empty";
                case ServerManagers.TOO_LONG -> "the value is too long";
                case ServerManagers.DUPLICATE -> "that person or pattern is already on the list";
                case ServerManagers.NOT_FOUND -> "no such domain, box, person, pattern or list entry";
                case ServerManagers.NOT_PASSWORD -> "the domain's authentication is not password, so it keeps no account";
                case "bad-username" -> "the user name is not a valid login name";
                case "one-secret" -> "give exactly one of a password or a private key for each account";
                case "bad-key" -> "the private key could not be opened; check its passphrase";
                case "jump-required" -> "the domain names a jump host, so the jump host's account is needed too";
                case "jump-unexpected" -> "the domain names no jump host, so it takes no jump account";
                default -> o.reason();
            });
        }
        return o.value();
    }
}
