package com.daquv.quviagent.storedtime;

import java.time.ZoneId;

import javax.sql.DataSource;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.InstanceEntry;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.boot.model.TypeContributor;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 저장된 시각의 기준을 기동에서 한 번 정하고 Hibernate 에 건다. */
@Configuration(proxyBeanMethods = false)
class StoredTimes {

    @Bean
    static StoredTimeMark storedTimeMark(DataSource dataSource, AgentInstance self,
                                         @Value("${quvi.agent.stored-time.former-zone:}") String formerZone) {
        return new StoredTimeMark(dataSource, ZoneId.systemDefault(), zone(formerZone), self);
    }

    @Bean
    @DependsOnDatabaseInitialization
    static StoredTimeBasis storedTimeBasis(StoredTimeMark mark) {
        return mark.read();
    }

    @Bean
    static InstanceEntry instanceEntry(StoredTimeMark mark, StoredTimeJavaType type) {
        return address -> mark.enter(type::basis, address);
    }

    @Bean
    static StoredTimeJavaType storedTimeJavaType(StoredTimeBasis basis) {
        return new StoredTimeJavaType(basis);
    }

    @Bean
    static TypeContributor storedTimeType(StoredTimeJavaType type) {
        return (contributions, registry) -> contributions.contributeJavaType(type);
    }

    @Bean
    StoredTimeMove storedTimeMove(EntityManagerFactory entities, DataSource dataSource, StoredTimeJavaType type, AgentInstance self,
                                  @Value("${quvi.agent.coordination.stale-ms:90000}") long staleMs,
                                  @Value("${quvi.agent.stored-time.former-zone:}") String formerZone) {
        return new StoredTimeMove(entities.unwrap(SessionFactoryImplementor.class), dataSource, type, self,
                Math.max(1, staleMs / 1000), zone(formerZone));
    }

    private static ZoneId zone(String configured) {
        return configured.isBlank() ? null : ZoneId.of(configured.strip());
    }
}
