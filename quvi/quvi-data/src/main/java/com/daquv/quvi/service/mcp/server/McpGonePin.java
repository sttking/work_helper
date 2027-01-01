package com.daquv.quvi.service.mcp.server;

import java.util.Arrays;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.branchcontext.BranchContextService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * BOT 표면이 pin 한 Branch 가 머지·닫힘·삭제로 사라졌을 때 — 연결을 지금 main 으로 옮긴다. 읽기는 막을 까닭이 없고, 쓰기는 main
 * pin 규칙(main 에 바로 쓰지 않고 첫 쓰기에 지금 main 에서 fork)이 받으므로 엉뚱한 Branch 에 조용히 쓰일 일이 없다. 막으면 머지라는
 * 정상 작업 직후에 도구 목록이 통째로 사라진다.
 */
final class McpGonePin {

    private static final String MAIN = LayerVersion.MAIN_BRANCH_NAME;
    /** 알림 content 항목에 싣는 표지 — 결과가 다른 모양(사람에게 묻는 물음)으로 바뀔 때 알림을 골라 옮긴다. */
    static final String NOTICE_META = "quvi/branchMoved";

    private static final Pattern NOTICE =
            Pattern.compile("^(?:Branch '(?<name>.*)'|The Branch) that this connection was pinned to (?<how>[^,.]+)", Pattern.DOTALL);

    private McpGonePin() {
    }

    enum How {
        DELETED("was deleted"), MERGED("was merged into main"), CLOSED("was closed"), FORMER_MAIN("is a former main Version");

        private final String words;

        How(String words) {
            this.words = words;
        }
    }

    /**
     * 카드가 사람에게 보이는 말 — 알림 글은 서명한 state 로도 건너오므로 {@link Gone#notice()} 가 쓴 글에서 이름과 까닭을 읽는다.
     */
    static Said said(String notice) {
        Matcher m = NOTICE.matcher(notice);
        How how = !m.find() ? null
                : Arrays.stream(How.values()).filter(h -> h.words.equals(m.group("how"))).findFirst().orElse(null);
        if (how == null) {
            return Said.data(notice);
        }
        Said branch = m.group("name") == null ? Said.of("card.branchGone.unnamed")
                : Said.of("card.branchGone.named", "name", m.group("name"));
        return language -> Said.of("card.branchGone." + how, "branch", branch).in(language) + " "
                + Said.of("card.branchGone.after").in(language);
    }

    /** 사라진 Branch — 이름과 사라진 까닭. */
    record Gone(Long versionId, String branchName, How how) {

        /** 도구 응답 앞머리와 {@code branch} prompt 가 싣는 알림 — client 쪽 agent 와 사람이 읽는다. */
        String notice() {
            return notice(McpServer.branchCommand());
        }

        String notice(String branchCommand) {
            // 연결이 맺히기 전에 이미 지워진 Branch 는 이름을 알 길이 없다 — 빈 이름을 따옴표에 넣지 않는다.
            String subject = branchName == null || branchName.isBlank() ? "The Branch" : "Branch '" + branchName + "'";
            return subject + " that this connection was pinned to " + how.words + ", so this connection now "
                    + "reads the current main. Nothing was written to main. The next edit starts a new Branch from the "
                    + "current main; to continue on another Branch, the user runs " + branchCommand + " with its name.";
        }
    }

    /** 도구 결과 앞머리의 알림 글 — 없으면 null. */
    static String noticeOf(JsonNode callToolResult) {
        for (JsonNode item : callToolResult.path("content")) {
            if (item.path("_meta").path(NOTICE_META).asBoolean(false)) {
                return item.path("text").asText(null);
            }
        }
        return null;
    }

    /**
     * pin 한 Branch 가 사라졌는가 — 바꾸지 않고 본다. main pin·살아 있는(ACTIVE·PR_OPEN) Branch 는 null. 다른 Universe 의 Version
     * 이면 사라진 것이 아니라 null 이다: 그 pin 은 호출자가 거절한다(main 으로 옮기면 다른 Universe 의 일을 이 Universe 에서 잇는다).
     */
    static Gone of(McpSession session, SlVersionService versions) {
        Long pinned = session.getPinnedVersionId();
        if (pinned == null || session.isPinnedMain()) {
            return null;
        }
        LayerVersion v = versions.findVersionById(pinned).orElse(null);
        String name = session.getPinnedBranchName();
        if (v == null) {
            return new Gone(pinned, name, How.DELETED);
        }
        if (session.getUniverseId() != null && !Objects.equals(session.getUniverseId(), v.getUniverseId())) {
            return null;
        }
        if (MAIN.equalsIgnoreCase(v.getBranchName())) {
            return new Gone(pinned, name, How.FORMER_MAIN);
        }
        return switch (v.getStatus()) {
            case MERGED -> new Gone(pinned, name, How.MERGED);
            case CLOSED -> new Gone(pinned, name, How.CLOSED);
            default -> null;
        };
    }

    /**
     * 문 하나의 연결이 pin 한 살아 있는 Branch 의 versionId. main pin 이거나, 머지·닫힘·지움으로 살아 있지 않거나, 연결의 Universe 의
     * 것이 아니면 null(main)이다. 연결을 옮기지는 않는다.
     */
    static Long liveBranchOf(McpSession session, SlVersionService versions) {
        if (session.getSurface() != McpSurface.ONE || session.isPinnedMain() || session.getPinnedVersionId() == null) {
            return null;
        }
        return versions.findVersionById(session.getPinnedVersionId())
                .filter(v -> v.getStatus() == LayerVersionStatus.ACTIVE || v.getStatus() == LayerVersionStatus.PR_OPEN)
                .filter(v -> !MAIN.equalsIgnoreCase(v.getBranchName()))
                .filter(v -> session.getUniverseId() == null || Objects.equals(session.getUniverseId(), v.getUniverseId()))
                .map(LayerVersion::getVersionId)
                .orElse(null);
    }

    /**
     * 사라졌으면 연결을 지금 main 으로 옮기고, 채널 포인터가 아직 그 Branch 를 가리키면 지운다 — 재접속이 같은 Branch 에 다시 pin
     * 하지 않게. 그 사이 다른 연결이 포인터에 남긴 Branch 는 건드리지 않는다(첫 쓰기가 그것을 이어받는다, MSF-I2 row 4).
     * 계약: session lock 아래에서 부른다.
     *
     * @return 옮겼으면 사라진 Branch, 살아 있거나 main 이 없으면 null
     */
    static Gone repinMain(McpSession session, SlVersionService versions, BranchContextService branches) {
        Gone gone = of(session, versions);
        if (gone == null || session.getUniverseId() == null) {
            return null;
        }
        LayerVersion main = versions.findMainVersionForUniverse(session.getUniverseId()).orElse(null);
        if (main == null) {
            return null;
        }
        // 옮기기 전에 읽는다 — 옮긴 뒤 읽기가 실패하면 알림 없이 main 에 남고, 다음 호출은 옮겨진 줄 모른다.
        BranchContextService.BranchSnapshot pointer =
                branches.mcpChannelPin(session.getUserId(), session.getUniverseId());
        session.pinBranch(main.getVersionId(), MAIN, true);
        if (pointer != null && Objects.equals(pointer.versionId(), gone.versionId())) {
            branches.forgetMcpBranch(session.getUserId(), session.getUniverseId());
        }
        return gone;
    }
}
