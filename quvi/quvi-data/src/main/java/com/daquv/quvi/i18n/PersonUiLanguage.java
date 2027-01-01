package com.daquv.quvi.i18n;

import com.daquv.quvi.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 한 사람에게 걸리는 화면 언어 — 고른 값, 없으면 배포 언어. quvi-data 가 그 사람에게 쓰는 문장이 이 언어를 따른다. */
@Slf4j
@Component
public class PersonUiLanguage {

    private final UserRepository userRepository;
    private final DeploymentUiLanguage deploymentUiLanguage;

    public PersonUiLanguage(UserRepository userRepository, DeploymentUiLanguage deploymentUiLanguage) {
        this.userRepository = userRepository;
        this.deploymentUiLanguage = deploymentUiLanguage;
    }

    /**
     * 던지지 않는다 — 실패 문장을 쓰는 자리에서 부르므로 여기서 던지면 그 실패를 알리지 못한다. 사람이 없거나(MCP·API 직접 호출의
     * 가상 사용자 포함) 읽지 못하면 배포 언어다.
     */
    public UiLanguage of(String userId) {
        if (userId == null || userId.isBlank()) {
            return deploymentUiLanguage.get();
        }
        try {
            return userRepository.findLive(userId)
                    .map(user -> deploymentUiLanguage.appliedTo(user.getUiLanguage()))
                    .orElseGet(deploymentUiLanguage::get);
        } catch (RuntimeException e) {
            log.warn("화면 언어를 읽지 못해 배포 언어로 쓴다 (userId={}): {}", userId, e.toString());
            return deploymentUiLanguage.get();
        }
    }
}
