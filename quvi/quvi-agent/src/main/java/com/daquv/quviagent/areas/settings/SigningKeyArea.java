package com.daquv.quviagent.areas.settings;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.issuer.SigningKeyOperations;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.words.Words;

/** 설정 화면의 서명 키 탭 — 토큰을 찍는 키를 당장 간다. */
@Component
class SigningKeyArea extends SystemAdminArea {

    private final SigningKeyOperations keys;

    SigningKeyArea(SystemAdmins admins, SigningKeyOperations keys) {
        super(admins);
        this.keys = keys;
    }

    @Override
    public String name() {
        return "signing-key";
    }

    // 사람이 누구인가·대화가 어디까지 닿는가를 정한다 — 나눠 주면 그 권한으로 System Admin 이 될 수 있다.
    @Override
    Optional<String> delegatedTo() {
        return Optional.empty();
    }

    @Override
    public String summary() {
        return "The key this server signs its tokens with: op 'run' rotates it now; the old key stays published until the "
                + "tokens it signed expire";
    }

    @Override
    public String screen() {
        return "Deployment settings, Signing key";
    }

    @Override
    public Set<String> ops() {
        return Set.of("run");
    }

    @Override
    public List<SettingField> fields() {
        return List.of();
    }

    @Override
    public Object read(String person) {
        return Map.of("hint", "The signing key is rotated with op 'run'; there is nothing else to read");
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        return new SettingPlan(null, List.of(change("signingKey", CardValue.word("currentKey"), CardValue.word("newKey"))),
                Words.say("card.effect.signing-key"), null);
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        try {
            return keys.rotate(person);
        } catch (SystemAdmins.Refused e) {
            throw SettingRefusal.forbidden(e.getMessage());
        }
    }
}
