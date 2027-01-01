package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.notification.NotificationMailSettings;
import com.daquv.quvi.service.sql.access.AttributeMappingService;
import com.daquv.quvi.service.sql.mask.AdminScreenGroup;
import com.daquv.quvi.service.sql.mask.MaskingExceptionService;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — Masking Exception·메일 통로의 허용 도메인·속성 이름 매핑이 text_store 칸에서 Universe 설정 행의
 * 컬럼으로 옮겨질 때, 업그레이드 전에 저장한 값이 그대로 서고 옛 칸은 지워지며, 끝 표시가 선 뒤에는 다시 읽지 않는다. 새 코드가 먼저 쓴 값은 덮이지 않고, 주인
 * Universe 가 없는 Masking Exception 은 옮기지 않고 지운다. 칸보다 긴 값은 옛 칸에 남고, 허용 도메인과 Masking Exception 은 그동안
 * 못 읽는 값으로 서서 잠금이 풀리지 않는다(메일은 보내지 못하고, 관리 화면 묶음은 가린다). 옮기기가 끝나기 전(변환이 실패한 기동)에
 * 옛 칸에만 있는 Masking Exception·허용 도메인도 못 읽는 값으로 서서, 빈 컬럼이 잠금을 풀지 않는다.
 *
 * Rule: DL-A2
 */
class SettingColumnsMigrationTest extends BaseUniverseIntegrationTest {

    private static final long GONE_UNIVERSE = 987_650_301L;

    @Autowired private SettingColumnsMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private UniverseConfigRepository universeConfigRepository;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private MaskingExceptionService maskingExceptions;
    @Autowired private NotificationMailSettings mailSettings;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(SettingColumnsMigration.MARKER_ID);
        ReflectionTestUtils.setField(migration, "markerSeen", false);
        universeConfigRepository.findById(UniverseConfig.DEPLOYMENT_ROW_ID).ifPresent(row -> {
            row.setNotificationMailAllowedDomains(null);
            row.setAttributeMapping(null);
            universeConfigRepository.save(row);
        });
    }

    @Test
    void savedSettingsStandAsTheyWere() {
        Long universeId = universeIdFor(1);
        textStoreService.write(TextStoreEntityType.MASKING_EXCEPTION, String.valueOf(universeId), "body",
                "{\"CONSOLE\":{\"SL_EDITOR\":\"ORIGINAL\"}}");
        textStoreService.write(TextStoreEntityType.MASKING_EXCEPTION, String.valueOf(GONE_UNIVERSE), "body",
                "{\"CONSOLE\":{\"AUDITOR\":\"ORIGINAL\"}}");
        textStoreService.write(TextStoreEntityType.NOTIFICATION_MAIL, "deployment", "allowedDomains",
                "[\"example.com\"]");
        textStoreService.write(TextStoreEntityType.ATTRIBUTE_MAPPING, "GLOBAL", "body",
                "{\"entries\":[{\"source\":\"dept_cd\",\"name\":\"deptCd\",\"list\":false}]}");

        assertThat(migration.migrate()).isEqualTo(3);
        flush();

        assertThat(maskingExceptions.read(universeId).cells())
                .containsEntry(AdminScreenGroup.CONSOLE, Map.of(QuviRole.SL_EDITOR, MaskingExceptionService.Choice.ORIGINAL));
        assertThat(mailSettings.current().allowedDomains()).containsExactly("example.com");
        assertThat(deploymentRow().getAttributeMapping()).contains("\"deptCd\"");
        assertThat(textStoreService.exists(TextStoreEntityType.MASKING_EXCEPTION, String.valueOf(GONE_UNIVERSE), "body"))
                .isFalse();
        assertThat(universeConfigRepository.findById(GONE_UNIVERSE)).isEmpty();
        assertLegacyGone(universeId);
        assertThat(startupCorrections.existsById(SettingColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aMappingNewCodeAlreadyWroteIsNotOverwrittenAndAFinishedRunReadsNothing() {
        universeConfigRepository.editRow(UniverseConfig.DEPLOYMENT_ROW_ID,
                row -> row.setAttributeMapping("{\"entries\":[{\"source\":\"new_cd\",\"name\":\"newCd\",\"list\":false}]}"));
        textStoreService.write(TextStoreEntityType.ATTRIBUTE_MAPPING, "GLOBAL", "body",
                "{\"entries\":[{\"source\":\"dept_cd\",\"name\":\"deptCd\",\"list\":false}]}");

        migration.run(null);
        assertThat(textStoreService.exists(TextStoreEntityType.ATTRIBUTE_MAPPING, "GLOBAL", "body")).isFalse();
        textStoreService.write(TextStoreEntityType.ATTRIBUTE_MAPPING, "GLOBAL", "body",
                "{\"entries\":[{\"source\":\"dept_cd\",\"name\":\"deptCd\",\"list\":false}]}");
        migration.run(null);
        flush();

        assertThat(deploymentRow().getAttributeMapping()).contains("\"newCd\"");
        assertThat(textStoreService.exists(TextStoreEntityType.ATTRIBUTE_MAPPING, "GLOBAL", "body")).isTrue();
    }

    @Test
    void valuesLongerThanTheColumnStayBehindAndTheLocksHold() {
        Long universeId = universeIdFor(1);
        String longMasking = "{\"CONSOLE\":{\"SL_EDITOR\":\"ORIGINAL\"},\"pad\":\""
                + "x".repeat(MaskingExceptionService.MAX_JSON_BYTES) + "\"}";
        String longDomains = "[\"" + "a".repeat(NotificationMailSettings.MAX_DOMAINS_JSON_BYTES) + ".example.com\"]";
        String longMapping = "{\"entries\":[{\"source\":\"" + "s".repeat(AttributeMappingService.MAX_JSON_BYTES)
                + "\",\"name\":\"deptCd\",\"list\":false}]}";
        textStoreService.write(TextStoreEntityType.MASKING_EXCEPTION, String.valueOf(universeId), "body", longMasking);
        textStoreService.write(TextStoreEntityType.NOTIFICATION_MAIL, "deployment", "allowedDomains", longDomains);
        textStoreService.write(TextStoreEntityType.ATTRIBUTE_MAPPING, "GLOBAL", "body", longMapping);

        assertThat(migration.migrate()).isZero();
        flush();

        assertThat(maskingExceptions.read(universeId).unreadable()).isTrue();
        assertThatThrownBy(() -> mailSettings.current()).isInstanceOf(IllegalStateException.class);
        assertThat(mailSettings.view(true).allowedDomainsUnreadable()).isTrue();
        assertThat(deploymentRow().getAttributeMapping()).isNull();
        assertThat(textStoreService.read(TextStoreEntityType.MASKING_EXCEPTION, String.valueOf(universeId), "body"))
                .isEqualTo(longMasking);
        assertThat(textStoreService.read(TextStoreEntityType.NOTIFICATION_MAIL, "deployment", "allowedDomains"))
                .isEqualTo(longDomains);
        assertThat(textStoreService.read(TextStoreEntityType.ATTRIBUTE_MAPPING, "GLOBAL", "body")).isEqualTo(longMapping);

        mailSettings.saveDomains(List.of("example.com"));
        assertThat(mailSettings.current().allowedDomains()).containsExactly("example.com");
    }

    @Test
    void beforeTheMoveFinishesSettingsLeftInTheOldPlaceKeepTheirLocks() {
        Long universeId = universeIdFor(1);
        textStoreService.write(TextStoreEntityType.MASKING_EXCEPTION, String.valueOf(universeId), "body",
                "{\"CONSOLE\":{\"SL_EDITOR\":\"ORIGINAL\"}}");
        textStoreService.write(TextStoreEntityType.NOTIFICATION_MAIL, "deployment", "allowedDomains",
                "[\"example.com\"]");
        flush();

        // 끝 표시가 없고 컬럼은 비었다 — 변환이 실패한 기동이다.
        assertThat(maskingExceptions.read(universeId).unreadable()).isTrue();
        assertThatThrownBy(() -> mailSettings.current()).isInstanceOf(IllegalStateException.class);
        assertThat(mailSettings.view(true).allowedDomainsUnreadable()).isTrue();

        migration.migrate();
        flush();

        assertThat(maskingExceptions.read(universeId).unreadable()).isFalse();
        assertThat(mailSettings.current().allowedDomains()).containsExactly("example.com");
    }

    private UniverseConfig deploymentRow() {
        return universeConfigRepository.findById(UniverseConfig.DEPLOYMENT_ROW_ID).orElseThrow();
    }

    private void flush() {
        entityManager.flush();
        entityManager.clear();
    }

    private void assertLegacyGone(Long universeId) {
        assertThat(textStoreService.exists(TextStoreEntityType.MASKING_EXCEPTION, String.valueOf(universeId), "body"))
                .isFalse();
        assertThat(textStoreService.exists(TextStoreEntityType.NOTIFICATION_MAIL, "deployment", "allowedDomains"))
                .isFalse();
        assertThat(textStoreService.exists(TextStoreEntityType.ATTRIBUTE_MAPPING, "GLOBAL", "body")).isFalse();
    }
}
