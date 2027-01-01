package com.daquv.quviagent.group;

import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.account.AccountDeletions;
import com.daquv.quviagent.account.AccountReach;

/** 계정이 Group 을 거쳐 닿는 것을 계정의 모양에 싣고, 계정을 지우면 그 사람의 구성원 줄과 Request Attribute 를 함께 지운다. */
@Component
class GroupAccounts implements AccountReach, AccountDeletions {

    private final Memberships memberships;
    private final KeptAttributes attributes;
    private final QuringGroupMemberRepository members;

    GroupAccounts(Memberships memberships, KeptAttributes attributes, QuringGroupMemberRepository members) {
        this.memberships = memberships;
        this.attributes = attributes;
        this.members = members;
    }

    @Override
    public List<Long> universesOf(String userId) {
        return memberships.universesOf(userId);
    }

    @Override
    public Map<String, Object> attributesOf(String userId) {
        return attributes.claims(userId);
    }

    @Override
    public void accountDeleted(String userId) {
        members.deleteByUserId(userId);
        attributes.accountDeleted(userId);
    }
}
