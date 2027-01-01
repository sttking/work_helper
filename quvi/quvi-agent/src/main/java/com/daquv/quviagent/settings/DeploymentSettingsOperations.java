package com.daquv.quviagent.settings;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.contract.DeploymentSettingsApi;
import com.daquv.quviagent.group.Groups;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.runtime.tool.websearch.WebSearch;
import com.daquv.quviagent.runtime.tool.websearch.WebSearchChoice;
import com.daquv.quviagent.store.RoomStore.Kind;

/**
 * 설정(웹 검색·대화와 그 파일의 보관 기간은 배포 전체, 대화 화면 자리의 하한선은 Universe 별)을 System Admin 이나 그 설정의 권한을 가진 사람이 읽고 바꾸는 일 — 설정 화면의 컨트롤러와 대화의 설정 도구가 같은 이 서비스를
 * 부른다. 문·검증·감사가 여기 한 곳에 있다.
 *
 * <p>계약: {@link SystemAdmins.Refused}, {@link WebSearchSettings.Rejected}, {@link SettingRejectedException} 을 던질 수 있다.
 */
@Service
public class DeploymentSettingsOperations {

    static final String REFUSED = "only a System Admin or a holder of %s changes this setting";

    private static final String BRANDING_REFUSED = "only a System Admin changes the product's name and look";

    private static final String USAGE_RETENTION_REFUSED = "only a System Admin changes how long the usage history is kept";

    private static final String ATTACHMENTS_REFUSED = "only a System Admin changes the attachment limits";

    private static final String WORKSPACE_RETENTION_REFUSED = "only a System Admin changes how long conversations' files are kept";

    private static final String PERSONAL_CONTEXT_REFUSED = "only a System Admin changes whether people use their own "
            + "Memory and Skills";

    private static final String START_APP_VIEW_REFUSED = "only a System Admin changes how the app people sign in to is shown";
    private static final String VOICE_KEY_REFUSED = "only a System Admin changes the key that calls the voice for everyone";
    private static final String VOICE_WAITING_REFUSED = "only a System Admin changes what the voice says for everyone while work "
            + "is under way";

    private final SystemAdmins admins;
    private final WebSearchSettings webSearchSettings;
    private final ObjectProvider<WebSearch> webSearch;
    private final ChatSurfaceFloors floors;
    private final Groups groups;
    private final ImageAttachmentPolicy imagePolicy;
    private final ConversationRetentionSettings retentionSettings;
    private final UsageRetentionSettings usageRetention;
    private final WorkspaceRetentionSettings workspaceRetention;
    private final RoomSettings roomSettings;
    private final AttachmentSettings attachments;
    private final Branding branding;
    private final PersonalContextSetting personalContext;
    private final StartAppViewSetting startAppView;
    private final VoiceKeySetting voiceKey;
    private final VoiceWaitingSetting voiceWaiting;
    private final Accounts accounts;
    private final AuditLog audit;

    DeploymentSettingsOperations(SystemAdmins admins, WebSearchSettings webSearchSettings,
                                 ObjectProvider<WebSearch> webSearch, ChatSurfaceFloors floors, Groups groups,
                                 ImageAttachmentPolicy imagePolicy, ConversationRetentionSettings retentionSettings,
                                 UsageRetentionSettings usageRetention, WorkspaceRetentionSettings workspaceRetention,
                                 RoomSettings roomSettings, AttachmentSettings attachments, Branding branding,
                                 PersonalContextSetting personalContext, StartAppViewSetting startAppView, VoiceKeySetting voiceKey,
                                 VoiceWaitingSetting voiceWaiting,
                                 Accounts accounts, AuditLog audit) {
        this.admins = admins;
        this.webSearchSettings = webSearchSettings;
        this.webSearch = webSearch;
        this.floors = floors;
        this.groups = groups;
        this.imagePolicy = imagePolicy;
        this.retentionSettings = retentionSettings;
        this.usageRetention = usageRetention;
        this.workspaceRetention = workspaceRetention;
        this.roomSettings = roomSettings;
        this.attachments = attachments;
        this.branding = branding;
        this.personalContext = personalContext;
        this.startAppView = startAppView;
        this.voiceKey = voiceKey;
        this.voiceWaiting = voiceWaiting;
        this.accounts = accounts;
        this.audit = audit;
    }

    private void require(String userId, String permission) {
        admins.require(userId, permission, REFUSED.formatted(permission));
    }

    public DeploymentSettingsApi.WebSearch webSearch(String userId) {
        require(userId, SettingPermissions.WEB_SEARCH_CONFIGURE);
        return view(webSearchSettings.get());
    }

    public DeploymentSettingsApi.WebSearch changeWebSearch(String userId, DeploymentSettingsApi.WebSearch body) {
        require(userId, SettingPermissions.WEB_SEARCH_CONFIGURE);
        WebSearchChoice next = webSearchSettings.change(userId,
                new WebSearchSettings.Patch(body.backend(), body.model(), body.mcpTool()));
        // 검색어도 키도 싣지 않는다 — 어느 백엔드로 바꿨는지만 남는다.
        audit.record(new AuditEntry(Instant.now(), null, null, userId, AuditEntry.Action.SETTING_CHANGED,
                "setting:web-search", null, next.backend() == null ? "off" : next.backend(), null, null));
        return view(next);
    }

    /** @param universeId 읽을 Universe — null 이면 고를 수 있는 것 가운데 가장 작은 id */
    public DeploymentSettingsApi.ChatSurfaces chatSurfaces(String userId, Long universeId) {
        require(userId, SettingPermissions.CHAT_SURFACE_CONFIGURE);
        List<Long> universes = universes(userId);
        Long chosen = universeId != null ? universeId : universes.isEmpty() ? null : universes.get(0);
        return chatSurfacesView(chosen, universes);
    }

    /**
     * @throws SettingRejectedException 모르는 Universe·자리·하한선
     */
    public DeploymentSettingsApi.ChatSurfaces changeChatSurface(String userId,
                                                                DeploymentSettingsApi.ChatSurfaceChange body) {
        require(userId, SettingPermissions.CHAT_SURFACE_CONFIGURE);
        List<Long> universes = universes(userId);
        if (body.universeId() == null || !universes.contains(body.universeId())) {
            throw new SettingRejectedException("universeId must be one of the Universes to choose among");
        }
        ChatSurface surface = ChatSurface.byKey(body.surface());
        if (surface == null) {
            throw new SettingRejectedException("surface must be one of " + String.join(", ", ChatSurface.keys()));
        }
        ChatUiFloor next = floors.change(userId, body.universeId(), surface, body.floor());
        audit.record(new AuditEntry(Instant.now(), null, null, userId, AuditEntry.Action.SETTING_CHANGED,
                "setting:chat-surface:" + surface.key() + ":" + body.universeId(), null, next.name(), null, null));
        return chatSurfacesView(body.universeId(), universes);
    }

    public DeploymentSettingsApi.ConversationRetention conversationRetention(String userId) {
        require(userId, SettingPermissions.CONVERSATION_RETENTION_CONFIGURE);
        return view(retentionSettings.current());
    }

    public DeploymentSettingsApi.ConversationRetention changeConversationRetention(String userId,
                                                                                    Integer days) {
        require(userId, SettingPermissions.CONVERSATION_RETENTION_CONFIGURE);
        ConversationRetentionSettings.Current next = retentionSettings.change(userId, days);
        // 몇 일로 바꿨는지만 남는다 — 비웠으면 default.
        audit.record(new AuditEntry(Instant.now(), null, null, userId, AuditEntry.Action.SETTING_CHANGED,
                "setting:conversation-retention", null, days == null ? "default" : String.valueOf(days), null, null));
        return view(next);
    }

    /** 사용량 이력을 며칠 보관하는가 — 0 이면 지우지 않는다. */
    public int usageRetentionDays(String userId) {
        admins.require(userId, USAGE_RETENTION_REFUSED);
        return usageRetention.days();
    }

    /** @throws SettingRejectedException 범위 밖의 값 */
    public int changeUsageRetention(String userId, int days) {
        admins.require(userId, USAGE_RETENTION_REFUSED);
        usageRetention.change(userId, days);
        audit.record(new AuditEntry(Instant.now(), null, null, userId, AuditEntry.Action.SETTING_CHANGED,
                "setting:usage-retention", null, String.valueOf(days), null, null));
        return days;
    }

    public WorkspaceRetentionSettings.Current workspaceRetention(String userId) {
        admins.require(userId, WORKSPACE_RETENTION_REFUSED);
        return workspaceRetention.current();
    }

    /** @throws SettingRejectedException 범위 밖의 값 */
    public WorkspaceRetentionSettings.Current changeWorkspaceRetention(String userId, Integer days) {
        admins.require(userId, WORKSPACE_RETENTION_REFUSED);
        WorkspaceRetentionSettings.Current next = workspaceRetention.change(userId, days);
        audit.record(new AuditEntry(Instant.now(), null, null, userId, AuditEntry.Action.SETTING_CHANGED,
                "setting:workspace-retention", null, days == null ? "default" : String.valueOf(days), null, null));
        return next;
    }

    public boolean personalContext(String userId) {
        admins.require(userId, PERSONAL_CONTEXT_REFUSED);
        return personalContext.enabled();
    }

    public boolean changePersonalContext(String userId, boolean enabled) {
        admins.require(userId, PERSONAL_CONTEXT_REFUSED);
        personalContext.change(userId, enabled);
        audit.record(new AuditEntry(Instant.now(), null, null, userId, AuditEntry.Action.SETTING_CHANGED,
                "setting:personal-context", null, enabled ? "on" : "off", null, null));
        return enabled;
    }

    /** 로그인하면 열리는 앱의 모양 — 고르지 않은 사람에게 서는 배포의 기본. */
    public String startAppView(String userId) {
        admins.require(userId, START_APP_VIEW_REFUSED);
        return startAppView.get();
    }

    /** @throws SettingRejectedException 모르는 모양 */
    public String changeStartAppView(String userId, String view) {
        admins.require(userId, START_APP_VIEW_REFUSED);
        startAppView.change(userId, view);
        audit.record(new AuditEntry(Instant.now(), null, null, userId, AuditEntry.Action.SETTING_CHANGED,
                "setting:start-app-view", null, view, null, null));
        return view;
    }

    /** 보이스를 부르는 단축키 — 고르지 않은 사람에게 서는 배포의 기본. */
    public String voiceKey(String userId) {
        admins.require(userId, VOICE_KEY_REFUSED);
        return voiceKey.get();
    }

    /** @throws SettingRejectedException 단축키로 쓸 수 없는 글 */
    public String changeVoiceKey(String userId, String key) {
        admins.require(userId, VOICE_KEY_REFUSED);
        voiceKey.change(userId, key);
        audit.record(new AuditEntry(Instant.now(), null, null, userId, AuditEntry.Action.SETTING_CHANGED,
                "setting:voice-key", null, key, null, null));
        return key;
    }

    /** 맡긴 일을 기다리게 하며 보이스가 하는 말 — 고르지 않은 사람에게 서는 배포의 기본. */
    public VoiceWaitingSetting.Words voiceWaiting(String userId) {
        admins.require(userId, VOICE_WAITING_REFUSED);
        return voiceWaiting.get();
    }

    /** @throws SettingRejectedException 허용 밖의 값 */
    public VoiceWaitingSetting.Words changeVoiceWaiting(String userId, VoiceWaitingSetting.Words words) {
        admins.require(userId, VOICE_WAITING_REFUSED);
        voiceWaiting.change(userId, words);
        audit.record(new AuditEntry(Instant.now(), null, null, userId, AuditEntry.Action.SETTING_CHANGED,
                "setting:voice-waiting", null, "takingOn-" + words.takingOn() + ".stillAfter-" + words.stillAfter()
                + ".stillEvery-" + words.stillEvery(), null, null));
        return words;
    }

    private static DeploymentSettingsApi.ConversationRetention view(ConversationRetentionSettings.Current c) {
        return new DeploymentSettingsApi.ConversationRetention(c.days(), c.deploymentDefault(), c.stored());
    }

    public DeploymentSettingsApi.Rooms rooms(String userId) {
        require(userId, SettingPermissions.ROOM_SETTINGS_CONFIGURE);
        return view(roomSettings.current());
    }

    public DeploymentSettingsApi.Rooms changeRooms(String userId, DeploymentSettingsApi.Rooms body) {
        require(userId, SettingPermissions.ROOM_SETTINGS_CONFIGURE);
        DeploymentSettingsApi.Rooms before = view(roomSettings.current());
        DeploymentSettingsApi.Rooms next = view(roomSettings.change(userId, new RoomSettings.Change(body.directDays(),
                body.groupDays(), body.noticeDays(), body.agentsRead(), body.agentAccessRestricted())));
        auditRoom(userId, "directDays", before.directDays(), next.directDays());
        auditRoom(userId, "groupDays", before.groupDays(), next.groupDays());
        auditRoom(userId, "noticeDays", before.noticeDays(), next.noticeDays());
        auditRoom(userId, "agentsRead", before.agentsRead(), next.agentsRead());
        auditRoom(userId, "agentAccessRestricted", before.agentAccessRestricted(), next.agentAccessRestricted());
        return next;
    }

    // 바뀐 값마다 한 줄 — 무엇을 얼마로 바꿨는지가 남는다.
    private void auditRoom(String userId, String field, Object before, Object next) {
        if (!next.equals(before)) {
            audit.record(new AuditEntry(Instant.now(), null, null, userId, AuditEntry.Action.SETTING_CHANGED,
                    "setting:rooms." + field, null, String.valueOf(next), null, null));
        }
    }

    private static DeploymentSettingsApi.Rooms view(RoomSettings.Current c) {
        return new DeploymentSettingsApi.Rooms(c.days().get(Kind.DIRECT), c.days().get(Kind.GROUP),
                c.days().get(Kind.NOTICE), c.agentsRead(), c.accessRestricted());
    }

    public AttachmentSettings.Current attachments(String userId) {
        admins.require(userId, ATTACHMENTS_REFUSED);
        return attachments.current();
    }

    /** @throws SettingRejectedException 음수이거나 확장자 목록이 너무 길다 */
    public AttachmentSettings.Current changeAttachments(String userId, Map<AttachmentSettings.Limit, Long> limits,
                                                        List<String> blockedExtensions) {
        admins.require(userId, ATTACHMENTS_REFUSED);
        AttachmentSettings.Current before = attachments.current();
        AttachmentSettings.Current next = attachments.change(userId, limits, blockedExtensions);
        auditAttachments(userId, "maxFiles", before.maxFiles(), next.maxFiles());
        auditAttachments(userId, "maxFileBytes", before.maxFileBytes(), next.maxFileBytes());
        auditAttachments(userId, "maxTotalBytes", before.maxTotalBytes(), next.maxTotalBytes());
        auditAttachments(userId, "maxMediaBytes", before.maxMediaBytes(), next.maxMediaBytes());
        auditAttachments(userId, "minFreeBytes", before.minFreeBytes(), next.minFreeBytes());
        auditAttachments(userId, "maxRoomFiles", before.maxRoomFiles(), next.maxRoomFiles());
        auditAttachments(userId, "maxZipEntries", before.maxZipEntries(), next.maxZipEntries());
        auditAttachments(userId, "maxZipBytes", before.maxZipBytes(), next.maxZipBytes());
        auditAttachments(userId, "maxPreviewBytes", before.maxPreviewBytes(), next.maxPreviewBytes());
        auditAttachments(userId, "blockedExtensions", extensions(before), extensions(next));
        return next;
    }

    // 바뀐 값마다 한 줄 — 감사의 code 는 64자라 모두 한 줄에 적으면 뒤가 잘린다.
    private void auditAttachments(String userId, String field, Object before, Object next) {
        if (!next.equals(before)) {
            audit.record(new AuditEntry(Instant.now(), null, null, userId, AuditEntry.Action.SETTING_CHANGED,
                    "setting:attachment-limits." + field, null, String.valueOf(next), null, null));
        }
    }

    private static String extensions(AttachmentSettings.Current c) {
        return c.blockedExtensions().isEmpty() ? "none" : String.join(":", c.blockedExtensions());
    }

    public DeploymentSettingsApi.Branding branding(String userId) {
        admins.require(userId, BRANDING_REFUSED);
        return branding.current();
    }

    public DeploymentSettingsApi.Branding changeBranding(String userId, DeploymentSettingsApi.Branding body) {
        admins.require(userId, BRANDING_REFUSED);
        DeploymentSettingsApi.Branding before = branding.current();
        DeploymentSettingsApi.Branding next = branding.change(userId, body.productName(), body.primaryColor());
        auditBranding(userId, "productName", before.productName(), next.productName());
        auditBranding(userId, "primaryColor", before.primaryColor(), next.primaryColor());
        return next;
    }

    /** @param bytes null 이면 제품의 첫 그림으로 돌아간다 */
    public DeploymentSettingsApi.Branding changeBrandingImage(String userId, String slot, byte[] bytes) {
        admins.require(userId, BRANDING_REFUSED);
        Branding.Slot chosen = Branding.Slot.byKey(slot);
        String before = Branding.image(branding.current(), chosen);
        DeploymentSettingsApi.Branding next = bytes == null ? branding.clearImage(chosen)
                : branding.putImage(userId, chosen, bytes);
        auditBranding(userId, chosen.key(), before, Branding.image(next, chosen));
        return next;
    }

    private void auditBranding(String userId, String field, String before, String next) {
        if (!Objects.equals(before, next)) {
            audit.record(new AuditEntry(Instant.now(), null, null, userId, AuditEntry.Action.SETTING_CHANGED,
                    "setting:branding." + field, null, next == null ? "default" : next, null, null));
        }
    }

    // 고를 수 있는 Universe — Group 이 닿는 것, 이 사람이 직접 선 것, 그리고 Universe 를 고르지 않은 사람(0).
    private List<Long> universes(String userId) {
        TreeSet<Long> all = new TreeSet<>(groups.linkedUniverses());
        all.add(ChatSurfaceFloors.NO_UNIVERSE);
        accounts.usable(userId).ifPresent(a -> all.addAll(a.universeIds()));
        return List.copyOf(all);
    }

    private DeploymentSettingsApi.ChatSurfaces chatSurfacesView(Long universeId, List<Long> universes) {
        Map<String, String> shown = new LinkedHashMap<>();
        floors.floors(universeId).forEach((surface, floor) -> shown.put(surface.key(), floor.name()));
        return new DeploymentSettingsApi.ChatSurfaces(universeId, universes, shown, ChatUiFloor.names(),
                imagePolicy.deploymentOpen());
    }

    private DeploymentSettingsApi.WebSearch view(WebSearchChoice choice) {
        WebSearch search = webSearch.getIfAvailable();
        return new DeploymentSettingsApi.WebSearch(choice.backend(), choice.model(), choice.mcpTool(),
                search != null && search.on());
    }
}
