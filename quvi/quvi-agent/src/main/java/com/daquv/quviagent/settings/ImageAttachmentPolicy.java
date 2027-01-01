package com.daquv.quviagent.settings;

import java.util.function.BiPredicate;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.daquv.quviagent.account.Accounts;

/**
 * 그 대화가 선 Universe 에서 이 사람의 하한선이 그림 첨부를 여는가 — 작성란·업로드와, 그림을 모델에 보이는 {@code view} 가 같은 이것을 묻는다.
 * 배포 설정({@code quvi.agent.session.image-attachment})이 닫혀 있으면 하한선과 무관하게 모두에게 닫힌다.
 */
@Service
public class ImageAttachmentPolicy implements BiPredicate<String, Long> {

    private static final Logger log = LoggerFactory.getLogger(ImageAttachmentPolicy.class);

    private final boolean deploymentOpen;
    private final ChatSurfaceFloors floors;
    private final Accounts accounts;

    ImageAttachmentPolicy(@Value("${quvi.agent.session.image-attachment:true}") boolean deploymentOpen,
                          ChatSurfaceFloors floors, Accounts accounts) {
        this.deploymentOpen = deploymentOpen;
        this.floors = floors;
        this.accounts = accounts;
    }

    public boolean deploymentOpen() {
        return deploymentOpen;
    }

    // 읽지 못하면 닫힌 것으로 본다 — 그림을 받지 않는 쪽이 받아 모델에 보이는 쪽보다 낫다.
    public boolean admits(String person, Long universeId) {
        if (!deploymentOpen || person == null) {
            return false;
        }
        try {
            return accounts.usable(person).map(a -> floors.admits(a, universeId, ChatSurface.IMAGE_ATTACHMENT))
                    .orElse(false);
        } catch (RuntimeException e) {
            log.warn("그림 첨부의 하한선을 읽지 못해 닫힌 것으로 본다: {}", e.toString());
            return false;
        }
    }

    @Override
    public boolean test(String person, Long universeId) {
        return admits(person, universeId);
    }
}
