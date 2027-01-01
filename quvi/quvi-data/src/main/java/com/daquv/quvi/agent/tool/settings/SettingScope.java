package com.daquv.quvi.agent.tool.settings;

/**
 * 영역을 부르는 사람과 그 사람이 선 Universe — 읽기는 대화의 사람, 쓰기는 카드를 누른 사람이다.
 *
 * @param versionId 대화가 선 Version. Version 밖의 영역은 쓰지 않는다
 */
public record SettingScope(String userId, Long universeId, Long versionId, String sessionId) {

    public SettingScope(String userId, Long universeId, Long versionId) {
        this(userId, universeId, versionId, null);
    }
}
