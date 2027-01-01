package com.daquv.quviagent.areas.settings;

import static com.daquv.quviagent.areas.AreaSupport.change;
import static com.daquv.quviagent.areas.AreaSupport.changeNamed;
import static com.daquv.quviagent.areas.AreaSupport.list;
import static com.daquv.quviagent.areas.AreaSupport.longOf;
import static com.daquv.quviagent.areas.AreaSupport.require;
import static com.daquv.quviagent.areas.AreaSupport.requireId;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.CardPreview;
import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.toolscreen.ToolScreens;
import com.daquv.quviagent.words.Words;

import lombok.extern.slf4j.Slf4j;

/** MCP Server 의 도구에 붙이는 Tool Screen — 붙이고 고치기·지우기·되돌리기. 권한은 MCP Server 를 등록하는 것과 같다. */
@Slf4j
@Component
class ToolScreensArea implements SettingArea {

    private final ToolScreens screens;
    private final PcRoute.Source pcRoutes;

    ToolScreensArea(ToolScreens screens, PcRoute.Source pcRoutes) {
        this.screens = screens;
        this.pcRoutes = pcRoutes;
    }

    @Override
    public String name() {
        return "tool-screens";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.SETTINGS;
    }

    @Override
    public String summary() {
        return "Tool Screens: an HTML page attached to one tool of a registered MCP Server that draws the tool's results in "
                + "conversations. set attaches one or replaces the one attached, delete takes it off, restore brings a kept "
                + "version back. The id is <server>/<tool>, the tool by the name its server gives it; reading an id "
                + "returns its HTML and its last versions. state check means the tool's outputSchema changed since, "
                + "failed that a person's browser could not draw it";
    }

    @Override
    public String screen() {
        return "Deployment settings, Tool Screens";
    }

    @Override
    public boolean mayRead(String person) {
        return screens.mayEdit(person);
    }

    @Override
    public boolean mayEdit(String person) {
        return screens.mayEdit(person);
    }

    @Override
    public Set<String> ops() {
        return Set.of("set", "delete", "restore");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("html", "string", "set only: the name of the HTML file in this conversation, as ls shows it. "
                        + "One UTF-8 file of up to 1 MB with every script, style, image and font inside it: it loads "
                        + "nothing from outside and calls no tool. It speaks MCP Apps: after ui/initialize it is given the "
                        + "call's arguments in ui/notifications/tool-input and the result, content and structuredContent as "
                        + "the server gave them, in ui/notifications/tool-result. It must send "
                        + "ui/notifications/initialized within 5 seconds and draw an empty result and one of hundreds of "
                        + "items too. Take colors, fonts, radii and spacing from the CSS variables the page is given "
                        + "(--fill-*, --text-*, --border-*, --font-*, --type-*, --radius-*, --space-1 to --space-6), so it follows the light and dark theme"),
                SettingField.of("preview", "string", "set only: the name of a result file SaveToolResult saved for this "
                        + "tool. The card draws the HTML with it, so the person sees what they approve"),
                SettingField.of("reason", "string", "every op: one line saying why, kept with the version"),
                SettingField.of("version", "integer", "restore only: the version to bring back, from a read of the id"));
    }

    @Override
    public Object read(String person) {
        return guard(() -> screens.list(person));
    }

    @Override
    public Object detail(String person, String id) {
        Target target = target(id);
        return guard(() -> screens.detail(person, target.server(), target.tool()));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        Target target = target(requireId(edit));
        String reason = guard(() -> ToolScreens.reason(require(edit, "reason")));
        List<ConfirmCard.Change> changes = list();
        switch (edit.op()) {
            case "set" -> {
                ToolScreens.Checked checked = checked(person, edit, target);
                ToolScreens.Sample sample = guard(() -> ToolScreens.sample(target.server(), target.tool(),
                        edit.files().read(require(edit, "preview"), ToolScreens.SAMPLE_MAX_BYTES)));
                changes.add(changeNamed("html", Words.say("card.item.toolScreen"),
                        checked.replaces() ? CardValue.word("attachedNow") : null, require(edit, "html")));
                changes.add(change("reason", null, reason));
                return new SettingPlan(edit.id(), changes, Words.say("card.effect.tool-screens"), warning(checked, sample))
                        .showing(preview(checked, sample));
            }
            case "delete" -> {
                ToolScreens.Detail now = guard(() -> screens.detail(person, target.server(), target.tool()));
                if (now.html() == null) {
                    throw SettingRefusal.invalid("No Tool Screen is attached to '" + edit.id() + "' now");
                }
                changes.add(change("toolScreen", CardValue.word("attachedNow"), CardValue.word("takenOff")));
                changes.add(change("reason", null, reason));
                return new SettingPlan(edit.id(), changes, Words.say("card.effect.tool-screens.delete"), null);
            }
            case "restore" -> {
                Long version = version(edit);
                ToolScreens.Detail now = guard(() -> screens.detail(person, target.server(), target.tool()));
                ToolScreens.Version old = now.versions().stream()
                        .filter(v -> v.version() == version && v.restorable()).findFirst()
                        .orElseThrow(() -> SettingRefusal.invalid("'" + edit.id() + "' has no version " + version
                                + " to restore"));
                changes.add(change("toolScreen", now.html() == null ? null
                        : CardValue.word("version", "version", now.versions().get(0).version()),
                        CardValue.word("versionBy", "version", version, "person", old.changedBy(), "at", old.changedAt())));
                changes.add(change("reason", null, reason));
                return new SettingPlan(edit.id(), changes, Words.say("card.effect.tool-screens"), null);
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        }
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        Target target = target(requireId(edit));
        String reason = require(edit, "reason");
        return switch (edit.op()) {
            case "set" -> {
                ToolScreens.Checked checked = checked(person, edit, target);
                yield Map.of("version", guard(() -> screens.attach(person, checked, reason)));
            }
            case "delete" -> guard(() -> {
                screens.remove(person, target.server(), target.tool(), reason);
                return "removed";
            });
            case "restore" -> Map.of("version", guard(() -> screens.restore(person, target.server(), target.tool(),
                    version(edit), reason)));
            default -> throw SettingRefusal.invalid("not a write of this area");
        };
    }

    private CardPreview preview(ToolScreens.Checked checked, ToolScreens.Sample sample) {
        return new CardPreview() {
            @Override
            public boolean put(Place place) {
                return screens.keepPreview(place.sessionId(), place.workflowId(), place.callId(), place.person(), checked,
                        sample);
            }

            @Override
            public void drop(Place place) {
                try {
                    screens.dropPreview(place.workflowId(), place.callId());
                } catch (RuntimeException e) {
                    // 쓰기는 이미 끝났을 수 있다 — 걷지 못한 것이 그 답을 실패로 바꾸지 않는다. 대화·보존 기간과 함께 지워진다.
                    log.warn("a Tool Screen preview could not be removed: {}", e.getClass().getSimpleName());
                }
            }
        };
    }

    private static String warning(ToolScreens.Checked checked, ToolScreens.Sample sample) {
        List<String> warnings = new ArrayList<>();
        List<String> copied = sample.copiedInto(checked.html());
        if (!copied.isEmpty()) {
            warnings.add(Words.say("card.warning.tool-screens.copied", "texts", String.join(", ", copied)));
        }
        if (checked.declared()) {
            warnings.add(Words.say("card.warning.tool-screens.declared"));
        }
        return warnings.isEmpty() ? null : String.join(" ", warnings);
    }

    private record Target(String server, String tool) {
    }

    // 서버 이름에는 / 가 없다 — 도구 이름에는 있을 수 있다.
    private static Target target(String id) {
        int slash = id.indexOf('/');
        if (slash <= 0 || slash == id.length() - 1) {
            throw SettingRefusal.invalid("'id' is <server>/<tool>, the registered server's name and the tool's name");
        }
        return new Target(id.substring(0, slash), id.substring(slash + 1));
    }

    private static Long version(SettingEdit edit) {
        Long version = longOf(edit, "version");
        if (version == null) {
            throw SettingRefusal.missing("'version' is required");
        }
        return version;
    }

    private ToolScreens.Checked checked(String person, SettingEdit edit, Target target) {
        if (edit.files() == null) {
            throw SettingRefusal.precondition("This turn has no conversation files; write the HTML as a file in a "
                    + "conversation that has a workspace.");
        }
        byte[] file = edit.files().read(require(edit, "html"), ToolScreens.HTML_MAX_BYTES);
        PcRoute route = edit.sessionId() == null ? null : pcRoutes.of(edit.sessionId(), person);
        return guard(() -> screens.check(person, target.server(), target.tool(), file, route));
    }

    private static <T> T guard(Supplier<T> call) {
        try {
            return call.get();
        } catch (ToolScreens.Refused e) {
            throw e.forbidden() ? SettingRefusal.forbidden(e.getMessage()) : SettingRefusal.invalid(e.getMessage());
        }
    }
}
