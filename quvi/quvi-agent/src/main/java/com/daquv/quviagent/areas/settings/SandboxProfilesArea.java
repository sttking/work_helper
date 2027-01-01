package com.daquv.quviagent.areas.settings;

import static com.daquv.quviagent.areas.AreaSupport.changeNamed;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.SandboxProfilesApi;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.sandbox.SandboxProfiles;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.words.Words;

/** 설정 화면의 샌드박스 프로필 — 이름·이미지·환경변수. 이미지는 배포자가 만들어 참조만 등록한다. */
@Component
class SandboxProfilesArea extends SystemAdminArea {

    private final SandboxProfiles profiles;

    SandboxProfilesArea(SystemAdmins admins, SandboxProfiles profiles) {
        super(admins);
        this.profiles = profiles;
    }

    @Override
    public String name() {
        return "sandbox-profiles";
    }

    // 사람이 누구인가·대화가 어디까지 닿는가를 정한다 — 나눠 주면 그 권한으로 System Admin 이 될 수 있다.
    @Override
    Optional<String> delegatedTo() {
        return Optional.empty();
    }

    @Override
    public String summary() {
        return "Sandbox profiles: a named container environment (an image the deployer built, plus environment "
                + "variables, some only where the deployment names a package mirror) that a conversation picks for its "
                + "sandbox; a conversation that picks none uses the deployment's own image";
    }

    @Override
    public String screen() {
        return "Deployment settings, Sandbox";
    }

    @Override
    public Set<String> ops() {
        return Set.of("add", "update", "delete");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("name", "string", "Lower-case letters, digits, '.', '_' and '-' — the name a "
                        + "conversation picks it by"),
                SettingField.of("description", "string", "What it is for, shown to the person who picks"),
                SettingField.of("image", "string", "A container image reference the sandbox's docker already has or can "
                        + "pull; it must hold bash, tar, find and timeout"),
                SettingField.of("env", "object", "Environment variables by name, set on every container. Plain text "
                        + "that the sandbox's code can read — never a secret"),
                SettingField.of("mirrorEnv", "object", "Environment variables set only where the deployment names a "
                        + "package mirror; {mirror} in a value is the mirror's address and {mirrorHost} its host — how a "
                        + "tool of the image is pointed at the mirror"));
    }

    @Override
    public Object read(String person) {
        return profiles.view(person).profiles();
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        List<ConfirmCard.Change> changes = list();
        switch (edit.op()) {
            case "add" -> {
                SandboxProfilesApi.ProfileSave save = save(edit, null);
                changes.add(change("name", null, save.name()));
                changes.add(change("description", null, save.description()));
                changes.add(change("image", null, save.image()));
                env(changes, "env", null, save.env());
                env(changes, "mirrorEnv", null, save.mirrorEnv());
                return SettingPlan.of(save.name(), changes);
            }
            case "update" -> {
                SandboxProfilesApi.Profile now = current(person, edit.id());
                SandboxProfilesApi.ProfileSave save = save(edit, now);
                changed(changes, "name", now.name(), save.name());
                changed(changes, "description", now.description(), save.description());
                changed(changes, "image", now.image(), save.image());
                env(changes, "env", now.env(), save.env());
                env(changes, "mirrorEnv", now.mirrorEnv(), save.mirrorEnv());
                return new SettingPlan(now.name(), changes, Words.say("card.effect.sandbox-profiles.update"), null);
            }
            case "delete" -> {
                SandboxProfilesApi.Profile now = current(person, edit.id());
                changes.add(change("profile", now.name(), CardValue.word("deleted")));
                changes.add(change("conversations", now.conversations() == null ? null
                        : CardValue.word("conversationCount", "count", now.conversations()),
                        CardValue.word("deploymentImage")));
                return new SettingPlan(now.name(), changes, Words.say("card.effect.sandbox-profiles.delete"), null);
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        }
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return guarded(() -> switch (edit.op()) {
            case "add" -> profiles.create(person, save(edit, null)).profiles();
            case "update" -> profiles.update(person, edit.id(), save(edit, current(person, edit.id()))).profiles();
            case "delete" -> profiles.delete(person, edit.id()).profiles();
            default -> throw SettingRefusal.invalid("not a write of this area");
        });
    }

    private static void env(List<ConfirmCard.Change> changes, String field, Map<String, String> from,
                            Map<String, String> to) {
        Map<String, String> before = from == null ? Map.of() : from;
        Map<String, String> after = to == null ? Map.of() : to;
        Set<String> names = new LinkedHashSet<>(before.keySet());
        names.addAll(after.keySet());
        String item = "card.item." + field + ".one";
        for (String name : names) {
            if (!Objects.equals(before.get(name), after.get(name))) {
                changes.add(changeNamed(field, Words.say(item, "name", name),
                        variable(before.get(name)), variable(after.get(name))));
            }
        }
    }

    // 빈 값의 변수도 변수다 — 없는 것과 달리 보인다.
    private static CardValue variable(String value) {
        return value != null && value.isEmpty() ? CardValue.word("emptyText") : CardValue.of(value);
    }

    // 화면은 한 번에 통째로 저장한다 — 빠진 칸은 지금 값이다.
    private static SandboxProfilesApi.ProfileSave save(SettingEdit edit, SandboxProfilesApi.Profile now) {
        Map<String, Object> v = edit.values();
        return new SandboxProfilesApi.ProfileSave(
                v.containsKey("name") ? text(v.get("name")) : now == null ? null : now.name(),
                v.containsKey("description") ? text(v.get("description")) : now == null ? null : now.description(),
                v.containsKey("image") ? text(v.get("image")) : now == null ? null : now.image(),
                v.containsKey("env") ? strings("env", v.get("env")) : now == null ? null : now.env(),
                v.containsKey("mirrorEnv") ? strings("mirrorEnv", v.get("mirrorEnv")) : now == null ? null : now.mirrorEnv());
    }

    private static Map<String, String> strings(String field, Object value) {
        if (value == null) {
            return Map.of();
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw SettingRefusal.invalid("'" + field + "' is an object of variable names and text values");
        }
        Map<String, String> out = new LinkedHashMap<>();
        map.forEach((k, val) -> {
            if (val != null && !(val instanceof String)) {
                throw SettingRefusal.invalid("'" + field + "' values are text");
            }
            out.put(String.valueOf(k), val == null ? "" : (String) val);
        });
        return out;
    }

    private SandboxProfilesApi.Profile current(String person, String id) {
        if (id == null) {
            throw SettingRefusal.missing("'id' is required");
        }
        return profiles.view(person).profiles().stream().filter(p -> p.id().equals(id)).findFirst()
                .orElseThrow(() -> SettingRefusal.invalid("no such profile"));
    }

    private static <T> T guarded(Supplier<T> call) {
        try {
            return call.get();
        } catch (SandboxProfiles.Rejected e) {
            throw SettingRefusal.invalid(e.getMessage());
        } catch (SystemAdmins.Refused e) {
            throw SettingRefusal.forbidden(e.getMessage());
        }
    }
}
