package com.daquv.quviagent.pccall;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.issuer.IssuerSettings;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.llmsetting.LlmRegistry;
import com.daquv.quviagent.llmsetting.RegisteredModel;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.nativeapp.NativeLinks;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.settings.OrchestratorAdapterSettingsService;
import com.daquv.quviagent.settings.PcFileSettings;
import com.daquv.quviagent.settings.PcThing;
import com.daquv.quviagent.store.PersonsWords;
import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.workspace.Workspace;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** 턴마다 그 사람 자신의 PC 파일과 카메라와 명령줄, 화면·마우스·키보드에 닿는 도구를 짓는다(PCF-C1) — 대화를 만든 사람 자신의 턴에만(PCF-I12). */
@Component
public class PcFileTools {

    /** 앱이 이 말을 해야 자리를 청하고, 연 자리에서 찾고 읽고, 거두는 호출이 보인다. 허용을 모르는 앱은 이 말을 하지 않는다(PCF-C2). */
    static final String READS = "pc-grants";
    /** 앱이 이 말을 해야 저장하고, 새로 만들고, 되돌리고, 여는 호출이 보인다. */
    static final String CHANGES = "pc-changes";
    /** 앱이 이 말을 해야 옮기는 호출이 보인다. */
    static final String MOVES = "pc-move";
    /** 앱이 이 말을 해야 휴지통에 넣고 꺼내는 호출이 보인다. */
    static final String DELETES = "pc-delete";
    private static final int SAID = 500;
    /** 앱이 이 말을 해야 막기 호출이 보인다 — 기능이 꺼져 있어도 된다. */
    static final String BLOCKS = "pc-block";
    /** 앱이 이 말을 해야 카메라의 호출이 보인다 — 파일의 기능이 꺼져 있어도 된다(PCU-C1). */
    static final String CAMERA = "pc-camera";
    /** 앱이 이 말들 가운데 하나를 해야 명령의 호출이 보인다 — 그 PC 의 셸을 말한다(PCU-C4). */
    static final String POWERSHELL = "pc-powershell";
    static final String BASH = "pc-bash";
    /** 앱이 이 말을 해야 화면·마우스·키보드의 호출이 보인다 — 파일의 기능이 꺼져 있어도 된다(PCU-C1). */
    static final String CONTROL = "pc-control";

    /** 도구가 본 그림을 모델에게 보이는 길 — 오케스트레이터마다 다르다. */
    @FunctionalInterface
    public interface Pictures {
        /**
         * @param tool 그림을 본 도구의 이름
         * @return 모델이 이 그림을 보는가
         */
        boolean show(WorkflowControl control, String toolCallId, String tool, McpCallResult.Image image);
    }

    /**
     * 한 턴의 도구. 무엇을 할 수 있는지는 턴이 시작할 때 정해져 그 턴 안에서 바뀌지 않는다 — 읽을 수 있는 턴은 오케스트레이터가 주소를 여는 자기
     * 도구를 처음부터 끈다(PCF-I14).
     *
     * @param reads 이 턴에 PC 파일이 읽힐 수 있는가
     */
    public record Turn(boolean reads, List<ToolDefinition> definitions, List<ToolHandler> handlers) {
        public static final Turn NONE = new Turn(false, List.of(), List.of());
    }

    // 호출의 대기열은 대화 면에 기대므로 부를 때 찾는다.
    private final ObjectProvider<PcCalls> calls;
    private final QuringPcCallRepository records;
    private final NativeLinks links;
    private final PcFileSettings settings;
    private final SessionOwners owners;
    private final SessionStore sessions;
    private final IssuerSettings issuer;
    private final LlmRegistry models;
    private final OrchestratorAdapterSettingsService orchestrators;
    private final PersonsWords words;

    PcFileTools(ObjectProvider<PcCalls> calls, QuringPcCallRepository records, NativeLinks links, PcFileSettings settings,
                SessionOwners owners, SessionStore sessions, IssuerSettings issuer, LlmRegistry models,
                OrchestratorAdapterSettingsService orchestrators, PersonsWords words) {
        this.calls = calls;
        this.records = records;
        this.links = links;
        this.settings = settings;
        this.owners = owners;
        this.sessions = sessions;
        this.issuer = issuer;
        this.models = models;
        this.orchestrators = orchestrators;
        this.words = words;
    }

    /**
     * @param person 그 턴을 연 사람. 모르면 null
     * @param files  이 턴의 작업 공간 — 없으면 null 이고, 읽기는 거절된다
     * @param off    배포나 Group 이 끈 도구인가
     * @param pictures 카메라의 사진과 화면의 그림을 모델에게 보이는 길
     */
    public Turn turn(String person, String sessionId, Workspace files, ZoneId zone, Predicate<String> off,
                     Pictures pictures) {
        if (person == null || sessionId == null
                || !owners.of(sessionId).map(SessionOwners.Standing::ownerId).filter(person::equals).isPresent()) {
            return Turn.NONE;
        }
        boolean linked = links.isReachable(person);
        PcCalls queue = calls.getObject();
        List<ToolDefinition> defs = new ArrayList<>();
        List<ToolHandler> handlers = new ArrayList<>();
        boolean reads = false;
        PcCallWait wait = new PcCallWait(queue, person, sessionId);
        if (settings.get().on() && !off.test(ReadPcFilesTool.NAME)) {
            Optional<Boolean> can = queue.appCan(person, READS);
            reads = linked && can.orElse(true);
            defs.add(ReadPcFilesTool.definition());
            handlers.add(new ReadPcFilesTool(wait, this, !linked ? ReadPcFilesTool.NOT_LINKED : reads ? null : ReadPcFilesTool.OLD_APP,
                    person, sessionId, files, zone));
        }
        if (linked && queue.appCan(person, BLOCKS).orElse(false) && !off.test(EditPcFilesTool.NAME)) {
            PcFileSettings.Policy policy = settings.get();
            boolean changes = policy.on() && !policy.readingOnly() && files != null;
            defs.add(EditPcFilesTool.definition(changes));
            handlers.add(new EditPcFilesTool(wait, this, person, sessionId, files, changes));
        }
        if (settings.get().open(PcThing.CAMERA) && !off.test(PcCameraTool.NAME)) {
            defs.add(PcCameraTool.definition());
            handlers.add(new PcCameraTool(wait, this, !linked ? PcCameraTool.NOT_LINKED
                    : queue.appCan(person, CAMERA).orElse(true) ? null : PcCallWait.CANNOT_LOOK, person, sessionId, files, zone,
                    (control, id, image) -> pictures.show(control, id, PcCameraTool.NAME, image)));
        }
        PcFileSettings.Policy now = settings.get();
        if (now.open(PcThing.SCREEN) && !off.test(LookAtPcTool.NAME)) {
            PcControl pc = new PcControl(wait, this, !linked ? PcControl.NOT_LINKED
                    : queue.appCan(person, CONTROL).orElse(true) ? null : PcCallWait.CANNOT_CONTROL, person, sessionId, pictures);
            defs.add(LookAtPcTool.definition());
            handlers.add(new LookAtPcTool(pc));
            // 볼 수 없는 턴은 쓰지도 못한다 — 어디를 누르는지 모른다.
            if ((now.open(PcThing.MOUSE) || now.open(PcThing.KEYBOARD)) && !off.test(ControlPcTool.NAME)) {
                defs.add(ControlPcTool.definition());
                handlers.add(new ControlPcTool(pc));
            }
        }
        if (settings.get().open(PcThing.SHELL) && !off.test(PcShellTool.NAME)) {
            defs.add(PcShellTool.definition());
            handlers.add(new PcShellTool(queue, this, linked ? null : PcShellTool.NOT_LINKED, person, sessionId, files));
        }
        return new Turn(reads, List.copyOf(defs), List.copyOf(handlers));
    }

    PcFileSettings.Policy policy() {
        return settings.get();
    }

    boolean linked(String person) {
        return links.isReachable(person);
    }

    /** 이 턴에 사람이 친 말의 앞부분 — 앱의 창이 에이전트가 댄 까닭과 따로 보인다(PCF-I20). 사람이 친 말이 아니면 null. */
    String said(String person, String sessionId) {
        return words.ofLastTurn(sessionId, person).map(String::strip).map(said -> said.codePointCount(0, said.length()) <= SAID
                ? said : said.substring(0, said.offsetByCodePoints(0, SAID))).orElse(null);
    }

    /** 자리를 청하는 창과 함께 보는 대화의 물음이 말할 것(PCF-I8, PCF-I12) — 읽은 것이 가는 서버와 모델, 이 대화를 보는 다른 사람들. */
    ObjectNode about(String person, String sessionId) {
        ObjectNode about = JsonMappers.DEFAULT.createObjectNode().put("server", issuer.issuer()).put("model", model(sessionId));
        ArrayNode viewers = about.putArray("viewers");
        // 맡은 일의 답은 맡긴 대화에도 선다 — 그 대화를 보는 사람도 센다.
        Set<String> line = new LinkedHashSet<>();
        Set<String> others = new LinkedHashSet<>();
        for (String at = sessionId; at != null && line.add(at); at = records.handedBy(at).orElse(null)) {
            sessions.members(at).stream().filter(m -> m.isPerson() && !person.equals(m.id())).forEach(m -> others.add(m.id()));
        }
        others.forEach(other -> viewers.add(viewer(sessionId, other)));
        return about;
    }

    static ObjectNode policy(PcFileSettings.Policy policy, Long maxBytes) {
        ObjectNode out = JsonMappers.DEFAULT.createObjectNode();
        ArrayNode blocked = out.putArray("blocked");
        policy.blocked().forEach(blocked::add);
        out.put("heldOnly", policy.heldOnly()).put("maxBytes", maxBytes);
        PcFileSettings.Grant grant = policy.grant();
        out.putObject("grant").put("scope", grant.standing() ? "standing" : "conversation").put("subfolders", grant.subfolders())
                .put("standingAllowed", grant.standingAllowed()).put("standingDays", grant.standingDays());
        out.putObject("change").put("readingOnly", policy.readingOnly());
        ObjectNode look = out.putObject("look");
        policy.look().words().forEach(look.putArray("words")::add);
        policy.look().labels().forEach(look.putArray("labels")::add);
        policy.look().forms().forEach(look.putArray("forms")::add);
        look.put("unreadable", policy.look().runUnreadable() ? "run" : "ask");
        return out;
    }

    // PC 에는 사람의 id 를 주지 않는다 — 전에 승인한 사람인지만 가린다.
    private static String viewer(String sessionId, String person) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest((sessionId + "\n" + person).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // 대화가 고른 모델, 없으면 그 대화의 오케스트레이터에 배포가 정한 모델 — 그것도 없으면 오케스트레이터의 이름이다.
    private String model(String sessionId) {
        String chosen = sessions.chosen(sessionId).model();
        if (chosen != null) {
            return chosen;
        }
        String adapter = sessions.orchestratorOf(sessionId).orElse("");
        String set = switch (adapter) {
            case OrchestratorAdapterSettingsService.CLAUDE -> orchestrators.claudeSettings().model();
            case OrchestratorAdapterSettingsService.CODEX -> orchestrators.codexSettings().model();
            default -> models.current().defaultModel().map(RegisteredModel::modelName).orElse(null);
        };
        return set == null || set.isBlank() ? adapter : set;
    }
}
