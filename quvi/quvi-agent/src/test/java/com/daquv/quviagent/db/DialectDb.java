package com.daquv.quviagent.db;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.test.context.TestPropertySource;

/**
 * 시험이 {@code DB_URL}·{@code DB_USER}·{@code DB_PASS} 가 가리키는 실제 DBMS 를 자기 DB 로 쓰게 한다. 환경 변수가 없으면 건너뛰고,
 * 시험 전에 {@code quring_*} 줄을 비운다(같은 DB 를 클래스마다 다시 쓰므로 앞 클래스가 남긴 줄이 협조 표의 쓸기에 걸리지 않게).
 * 체인은 시험이 만드는 앱 context 가 적용한다 — 빈 DB 에 처음 적용하는 것은 {@link ChangelogApplyIT} 가 먼저 본다.
 */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Tag("dialect")
@EnabledIfEnvironmentVariable(named = "DB_URL", matches = ".+")
@ExtendWith(QuringRowsReset.class)
@TestPropertySource(properties = {"spring.datasource.url=${DB_URL}", "spring.datasource.username=${DB_USER:testuser}",
        "spring.datasource.password=${DB_PASS:testpw}"})
public @interface DialectDb {
}
