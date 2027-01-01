package com.daquv.quviagent.coordination;

import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;

/** 시험이 같은 DB 를 보는 "다른 프로세스"의 lease 를 짓는다. */
public final class LeasesOf {

    private LeasesOf() {
    }

    public static LeaseService instance(ApplicationContext context, AgentInstance who) {
        return new LeaseService(context.getBean(QuringLeaseRepository.class), who,
                context.getBean(PlatformTransactionManager.class));
    }
}
