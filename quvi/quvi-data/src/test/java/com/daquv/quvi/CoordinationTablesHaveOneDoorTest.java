package com.daquv.quvi;

import com.daquv.quvi.migration.boot.StartupCorrections;
import com.daquv.quvi.repository.InstanceMessageRepository;
import com.daquv.quvi.repository.LeaseRepository;
import com.daquv.quvi.repository.NotificationDailySentRepository;
import com.daquv.quvi.repository.NotificationHeldCountRepository;
import com.daquv.quvi.repository.NotificationSentMarkRepository;
import com.daquv.quvi.repository.McpOAuthGrantRepository;
import com.daquv.quvi.repository.OAuthCodeUseRepository;
import com.daquv.quvi.repository.RegisteredInstanceRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.instance.InstanceMessages;
import com.daquv.quvi.service.instance.InstanceRegistry;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthGrantStore;
import com.daquv.quvi.service.notification.NotificationLedger;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * Purpose: invariant — 다중 인스턴스 coordination table 마다 그 table 을 읽고 쓰는 class 는 하나다. 선점·만료·정리는 그 class 의
 * 한 문장들이 판정하므로, 다른 곳이 repository 를 직접 잡아 읽고 나서 쓰면 두 인스턴스가 함께 이기는 길이 조용히 생긴다.
 *
 * Rule: DEP-D17
 */
class CoordinationTablesHaveOneDoorTest {

    private static JavaClasses classes;

    @BeforeAll
    static void importClasses() {
        classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.daquv.quvi");
    }

    static Stream<Arguments> doors() {
        return Stream.of(
                Arguments.of(LeaseRepository.class, LeaseService.class),
                Arguments.of(RegisteredInstanceRepository.class, InstanceRegistry.class),
                Arguments.of(InstanceMessageRepository.class, InstanceMessages.class),
                Arguments.of(OAuthCodeUseRepository.class, McpOAuthGrantStore.class),
                Arguments.of(McpOAuthGrantRepository.class, McpOAuthGrantStore.class),
                Arguments.of(StartupCorrectionRepository.class, StartupCorrections.class),
                Arguments.of(NotificationDailySentRepository.class, NotificationLedger.class),
                Arguments.of(NotificationSentMarkRepository.class, NotificationLedger.class),
                Arguments.of(NotificationHeldCountRepository.class, NotificationLedger.class));
    }

    @ParameterizedTest
    @MethodSource("doors")
    void onlyItsDeviceTouchesACoordinationTable(Class<?> repository, Class<?> door) {
        noClasses()
                .that().doNotBelongToAnyOf(door, repository)
                .should().dependOnClassesThat().belongToAnyOf(repository)
                .as(repository.getSimpleName() + " 는 " + door.getSimpleName() + " 만 쓴다")
                .check(classes);
    }
}
