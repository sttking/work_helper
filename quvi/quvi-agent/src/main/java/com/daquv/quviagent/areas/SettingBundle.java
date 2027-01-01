package com.daquv.quviagent.areas;

/**
 * 도구 쌍 하나가 닿는 화면 묶음 — 읽기 도구 하나와 확인 카드로 쓰는 도구 하나. 영역은 묶음 하나에 속한다. 쌍의 이름은 {@code Read…}/{@code Edit…} 다.
 *
 * <p>불변식: 화면에 쓰기가 늘면 새 도구가 아니라 그 묶음의 영역이 는다(도구 수는 비용이다). Context 묶음은 화면마다 제 도구가 이미 있어
 * 새 도구 없이 그 도구가 {@code area} 인자를 받는다({@link #hosted}).
 */
public enum SettingBundle {

    /** 설정 화면 — 배포 전체의 값: 모델, 웹 검색, 이미지 첨부, 로그인 제공자, 계정 풀, 서명 키, MCP Server, 공지, 그리고 서버 화면의 관리. */
    SETTINGS("ReadSettings", "EditSettings", "Settings", false,
            "When asked to read or change how this deployment is set up — the models and their providers, the "
                    + "default and dictation model, how model calls are limited and retried, web search, image "
                    + "attachment, the sign-in provider, the Claude and Codex account pools, sandbox profiles, the "
                    + "signing key, registered MCP Servers, Announcements, who may use each customer domain, its kept "
                    + "accounts and host keys, the servers' always-ask patterns and the "
                    + "stop switches of the internal boxes — or the signed-in person's own API key for an MCP Server that "
                    + "takes one per person, and their own preferences: language, "
                    + "theme, time display, time zone, default effort and default model"),

    /** 사람 화면 — 계정·역할, Group, Request Attribute, Signup Code, Custom Role, IdP 값·역할 매핑, SCIM 토큰. */
    PEOPLE("ReadPeople", "EditPeople", "People", false,
            "When asked to read or change who can use this service and what they may do — accounts and their roles, "
                    + "expiry, passwords and second factor, Groups with their members, Universes and restrictions, "
                    + "Request Attributes, Signup Codes, Custom Roles, the IdP role mapping and kept values, the SCIM token"),

    /** 마켓 — 앱과 Skill 을 올리고, 고르고, 고치자고 하고, 유지 담당을 넘긴다. 누구나 쓰고 판정은 마켓이 한다. */
    MARKET("ReadMarket", "EditMarket", "Market", false,
            "When asked to read or change what is shared in the market — to put an app or a Skill up, pick or unpick one, "
                    + "move to another revision or follow updates, save a revision or take an item down, propose a "
                    + "change to one and decide the proposals on one's own items, or hand an item to someone else"),

    /** 앱 화면 — 내 앱을 나누고 복사하고 지우기, 조직 앱 올리기, 내 핀·별·폴더. 앱을 만드는 일은 캔버스의 도구가 한다. */
    APPS("ReadApps", "EditApps", "Apps", false,
            "When asked to read or change the apps one sees — to share one of one's own apps with chosen people or one's "
                    + "Universe, stop sharing it, copy one, delete one, publish or replace an organization app, pin "
                    + "apps or change their order, choose the app of one's first screen, or sort apps into one's own folders"),

    /** Memory·Skill 화면 — 화면마다 제 도구라(여기서는 {@code ListContexts}/{@code EditContext}) 영역이 그 도구의 인자가 된다. */
    CONTEXT("ListContexts", "EditContext", "Context editing", true, null);

    private final String readTool;
    private final String editTool;
    private final String group;
    private final boolean hosted;
    private final String when;

    SettingBundle(String readTool, String editTool, String group, boolean hosted, String when) {
        this.readTool = readTool;
        this.editTool = editTool;
        this.group = group;
        this.hosted = hosted;
        this.when = when;
    }

    public String readTool() {
        return readTool;
    }

    public String editTool() {
        return editTool;
    }

    /** 도구를 미루어 싣는 묶음의 이름. */
    public String group() {
        return group;
    }

    /** 이 묶음의 도구가 이미 화면의 도구라 새 도구를 세우지 않는가. */
    public boolean hosted() {
        return hosted;
    }

    /** 그 묶음을 펼칠 때. 새 도구가 없는(hosted) 묶음은 null. */
    public String when() {
        return when;
    }
}
