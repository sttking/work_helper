package com.daquv.quvi;

import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.fixture.SharedDatabaseLanes;

/**
 * Base class for all integration tests.
 * Sets up Spring Boot context and H2 database.
 *
 * <p>이 계열은 H2 몇 벌에 나뉘어 서고 벌마다 Spring 컨텍스트 하나를 함께 쓴다({@link SharedDatabaseLanes}) — 상속 체인이
 * 같은 설정을 쓰므로 부팅은 빌드당 벌 수만큼이다. ⛔ 하위 클래스에 {@code @MockBean}·{@code @TestPropertySource} 를 달면
 * 그 클래스만 자기 컨텍스트를 새로 띄운다. 그때는 {@link com.daquv.quvi.fixture.TestDatabases} 로 자기 DB 를 함께
 * 선언해야 한다.
 *
 * <p>락은 DB 마다 하나다. 떼지는 않는다 — 같은 DB 를 나란히 쓰면 rollback 하는 트랜잭션끼리 행이 부딪힌다. 이 클래스를
 * 상속하지 않고 자기 DB 를 선언하는 컨텍스트는 {@code "h2-" + 그 DB 이름} 을 락으로 건다.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = QuviApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
@Transactional
@ResourceLock(providers = SharedDatabaseLanes.class)
public abstract class BaseIntegrationTest {
}
