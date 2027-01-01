package com.daquv.quvi;

import com.daquv.quvi.repository.UserRepository;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * Purpose: invariant — 지운 계정의 행은 묘비로 남지만, 살아 있는 계정을 찾는 어느 자리에도 잡히지 않는다. 그래서 계정 행은
 * {@code Live} 가 붙은 조회로만 읽는다 — 상속받은 조회·삭제({@code findById}·{@code findAll}·{@code delete} 등)는 묘비까지
 * 돌려주거나 묘비를 지운다. 아래 허용 목록만 묘비를 함께 보는 것이 의도다: 옛 묘비를 행으로 세우는 기동 변환은 행이 이미
 * 있는지를 묻는다.
 *
 * Rule: AR-I16
 */
class DeletedAccountsStayOutOfLiveReadsTest {

    private static final String ALLOWED = "com\\.daquv\\.quvi\\.migration\\.boot\\.DeletedUserIdConversion(\\$.*)?";

    private static final Set<String> RAW = Set.of(
            "findById", "findAll", "findAllById", "existsById", "count", "exists", "findOne", "findBy",
            "getById", "getOne", "getReferenceById",
            "delete", "deleteById", "deleteAll", "deleteAllById", "deleteInBatch", "deleteAllInBatch",
            "deleteAllByIdInBatch");

    @Test
    void 계정_행은_Live_조회로만_읽는다() {
        JavaClasses classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.daquv.quvi");
        noClasses().that().haveNameNotMatching(ALLOWED)
                .should().callMethodWhere(new DescribedPredicate<JavaMethodCall>("UserRepository 의 상속 조회·삭제") {
                    @Override
                    public boolean test(JavaMethodCall call) {
                        return call.getTargetOwner().isEquivalentTo(UserRepository.class) && RAW.contains(call.getName());
                    }
                })
                .because("상속 조회는 지운 계정의 행(묘비)까지 돌려준다 — UserRepository 의 Live 조회를 쓴다")
                .check(classes);
    }
}
