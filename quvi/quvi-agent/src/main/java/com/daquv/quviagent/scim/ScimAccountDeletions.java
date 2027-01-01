package com.daquv.quviagent.scim;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.account.AccountDeletions;
import com.daquv.quviagent.store.LongTexts;

/**
 * 계정을 지우면 SCIM 이 그 사람에게 둔 것(externalId·보낸 마지막 모양)을 함께 지운다. 사람 관리가 생성 때 이것을 모으므로 사람 관리에
 * 기대는 것을 잡지 않는다.
 */
@Component
class ScimAccountDeletions implements AccountDeletions {

    private final QuringScimUserRepository externalIds;
    private final LongTexts texts;

    ScimAccountDeletions(QuringScimUserRepository externalIds, LongTexts texts) {
        this.externalIds = externalIds;
        this.texts = texts;
    }

    @Override
    public void accountDeleted(String userId) {
        externalIds.deleteByUserId(userId);
        texts.delete(ScimUsers.TEXT_TYPE, userId);
    }
}
