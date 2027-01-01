package com.daquv.quviagent.settings;

import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.permission.Permission;
import com.daquv.quviagent.permission.PermissionSource;

/**
 * System Admin 의 설정 가운데 Custom Role 로 나눠 줄 수 있는 것 — 그 문은 System Admin 이거나 이 권한을 가진 사람을 통과시킨다
 * ({@link SystemAdmins#require(String, String, String)}). 사람이 누구인가(IdP 연결·서명 키)와 대화가 어디까지 닿는가(샌드박스)를
 * 정하는 설정은 여기에 없다 — 나눠 주면 그 권한으로 System Admin 이 될 수 있다.
 */
@Component
public class SettingPermissions implements PermissionSource {

    public static final String LLM_CONFIGURE = "quring.llm.configure";
    public static final String WEB_SEARCH_CONFIGURE = "quring.web-search.configure";
    public static final String CHAT_SURFACE_CONFIGURE = "quring.chat-surface.configure";
    public static final String CONVERSATION_RETENTION_CONFIGURE = "quring.conversation-retention.configure";
    public static final String ROOM_SETTINGS_CONFIGURE = "quring.room-settings.configure";
    public static final String ORCHESTRATOR_ACCOUNT_MANAGE = "quring.orchestrator-account.manage";
    public static final String ORCHESTRATOR_ADAPTER_CONFIGURE = "quring.orchestrator-adapter.configure";
    public static final String PC_FILES_CONFIGURE = "quring.pc-files.configure";

    /** 이 권한 가운데 하나라도 묶인 Custom Role 은 Access Admin 이 자기에게 주지 못한다({@code CustomRoles}). */
    public static final Set<String> ALL = Set.of(LLM_CONFIGURE, WEB_SEARCH_CONFIGURE, CHAT_SURFACE_CONFIGURE,
            CONVERSATION_RETENTION_CONFIGURE, ROOM_SETTINGS_CONFIGURE, ORCHESTRATOR_ACCOUNT_MANAGE, ORCHESTRATOR_ADAPTER_CONFIGURE,
            PC_FILES_CONFIGURE);

    @Override
    public List<Permission> declared() {
        return List.of(
                new Permission(LLM_CONFIGURE, "Read and change the LLM settings: register, change, test and remove"
                        + " LLM providers and models, and set the default models, the call policy and the loop tuning."),
                new Permission(WEB_SEARCH_CONFIGURE, "Read and change what the deployment searches the web with."),
                new Permission(CHAT_SURFACE_CONFIGURE, "Read and change, per Universe, the floor of each spot on the"
                        + " chat screen."),
                new Permission(CONVERSATION_RETENTION_CONFIGURE, "Read and change how long conversations are kept."),
                new Permission(ROOM_SETTINGS_CONFIGURE, "Read and change how long the words of 1:1, group and Notice"
                        + " Rooms are kept, whether agents read a new room, and who may change that for one room."),
                new Permission(ORCHESTRATOR_ACCOUNT_MANAGE, "Read, add, pause, resume, reassign and remove the"
                        + " Orchestrator's accounts."),
                new Permission(ORCHESTRATOR_ADAPTER_CONFIGURE, "Read and change what each Orchestrator adapter runs"
                        + " with."),
                new Permission(PC_FILES_CONFIGURE, "Read and change what agents may do with files on people's PCs."));
    }
}
