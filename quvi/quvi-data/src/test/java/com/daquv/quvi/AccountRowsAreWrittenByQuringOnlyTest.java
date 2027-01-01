package com.daquv.quvi;

import com.daquv.quvi.entity.User;
import com.daquv.quvi.migration.boot.DeletedUserIdConversion;
import com.daquv.quvi.migration.boot.ProspectorOverlayColumnMigration;
import com.daquv.quvi.repository.CustomRoleMemberRepository;
import com.daquv.quvi.repository.CustomRoleRepository;
import com.daquv.quvi.repository.SignupCodeRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.prospector.ProspectorSettingsService;
import com.daquv.quvi.service.universe.teardown.UniverseConfigTeardown;
import com.daquv.quvi.service.user.UserService;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.hibernate.annotations.DynamicUpdate;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 계정·역할·Custom Role·Signup Code 의 행을 쓰는 곳은 quring 하나다. quvi-data 의 코드가 이 표들의
 * repository 로 쓰는 자리는 아래 목록뿐이고, 어느 것도 누가 무엇을 할 수 있는지를 정하지 않는다: Prospector 가 계정 행에 두는
 * 자기 설정, 본인이 고르는 언어·밝기, 계정이 서는 Universe, 옛 저장 자리의 값을 칸으로 옮기는 기동 변환, Universe 해체가 지우는 Signup Code.
 *
 * Rule: AR-I30
 */
class AccountRowsAreWrittenByQuringOnlyTest {

    private static final Set<Class<?>> REPOSITORIES = Set.of(UserRepository.class, UserRoleRepository.class,
            CustomRoleRepository.class, CustomRoleMemberRepository.class, SignupCodeRepository.class);

    @Test
    void 남은_쓰기는_목록의_것뿐이다() {
        Set<String> writers = new TreeSet<>();
        new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.daquv.quvi")
                .forEach(type -> type.getMethodCallsFromSelf().stream()
                        .filter(AccountRowsAreWrittenByQuringOnlyTest::writes)
                        .forEach(call -> writers.add(type.getSimpleName() + " " + call.getTargetOwner().getSimpleName()
                                + "#" + call.getName())));

        assertThat(writers).containsExactlyInAnyOrder(
                ProspectorSettingsService.class.getSimpleName() + " UserRepository#save",
                UserService.class.getSimpleName() + " UserRepository#save",
                SettingService.class.getSimpleName() + " UserRepository#save",
                ProspectorOverlayColumnMigration.class.getSimpleName() + " UserRepository#save",
                DeletedUserIdConversion.class.getSimpleName() + " UserRepository#save",
                UniverseConfigTeardown.class.getSimpleName() + " SignupCodeRepository#deleteByUniverseId");
    }

    @Test
    void 계정_행의_갱신은_바뀐_칸만_쓴다() {
        assertThat(User.class).hasAnnotation(DynamicUpdate.class);
    }

    private static boolean writes(JavaMethodCall call) {
        return REPOSITORIES.stream().anyMatch(r -> call.getTargetOwner().isEquivalentTo(r))
                && call.getName().matches("(save|delete|remove|insert|update|set|clear|increment|use|move|revoke|assign).*");
    }
}
