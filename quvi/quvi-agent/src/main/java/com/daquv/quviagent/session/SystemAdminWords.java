package com.daquv.quviagent.session;

import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.credential.FullAccountNotices;
import com.daquv.quviagent.words.Words;

import lombok.extern.slf4j.Slf4j;

/** 가득 찬 계정의 말을 쓸 수 있는 System Admin 모두에게 저마다의 언어로 남긴다 — 한 사람에게 남기지 못해도 나머지에게는 남긴다. */
@Slf4j
final class SystemAdminWords implements FullAccountNotices.Admins {

    private final SystemWords words;
    private final Accounts accounts;
    private final UnaryOperator<String> languageOf;

    SystemAdminWords(SystemWords words, Accounts accounts, UnaryOperator<String> languageOf) {
        this.words = words;
        this.accounts = accounts;
        this.languageOf = languageOf;
    }

    @Override
    public void tell(UnaryOperator<String> text) {
        Map<String, String> usable = accounts.usableNames();
        for (String admin : accounts.liveIdsHolding(Set.of(Role.SYSTEM_ADMIN))) {
            if (!usable.containsKey(admin)) {
                continue;
            }
            try {
                String language = languageOf.apply(admin);
                words.say(admin, usable.get(admin), Words.in(language, "account.title"),
                        new Entry.SystemMessage(SystemWords.newId(), Entry.SystemMessage.ACCOUNT_FULL, null,
                                text.apply(language)));
            } catch (RuntimeException e) {
                log.warn("[full-account] a System Admin was not told: {}", e.toString());
            }
        }
    }
}
