package com.daquv.quviagent.push;

import java.time.Clock;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.coordination.InstanceRole;
import com.daquv.quviagent.license.DeploymentLicense;

@Configuration
class PushConfig {

    @Bean
    PhoneStore phoneStore(QuringPushDeviceRepository devices, QuringPushNoticeRepository notices,
                          QuringPushReceiptRepository receipts, PlatformTransactionManager transactionManager) {
        return new PhoneStore(devices, notices, receipts, transactionManager, Clock.systemUTC());
    }

    @Bean(initMethod = "start", destroyMethod = "stop")
    PhoneLinks phoneLinks(PhoneStore store, Accounts accounts, DeploymentLicense license, InstanceRole role,
                          @Value("${quvi.agent.push.look-ms:1500}") long lookMs) {
        return PhoneLinks.of(store, accounts, license::serving, () -> !role.shared() || role.opensTurns(), lookMs);
    }

    @Bean
    Phones phones(PhoneStore store, PhoneLinks links, @Value("${quvi.agent.push.answer-wait-ms:6000}") long answerMs) {
        return new Phones(store, links, answerMs);
    }

    @Bean
    WebSocketConfigurer phoneSocket(PhoneStore store, PhoneLinks links, Accounts accounts) {
        PhoneSocket socket = new PhoneSocket(store, links, id -> accounts.usable(id).isPresent());
        return registry -> registry.addHandler(socket, PhoneSocket.PATH).addInterceptors(socket).setAllowedOriginPatterns("*");
    }
}
