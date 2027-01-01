package com.daquv.quvi.fixture;

/**
 * Spring 컨텍스트 하나당 in-memory H2 하나를 주는 property 조각.
 *
 * <p>사용 — 이름은 컨텍스트마다 유일해야 한다:
 * <pre>{@code
 * @TestPropertySource(properties = TestDatabases.OWN + "mcp-server" + TestDatabases.OPTIONS)
 * }</pre>
 * 어노테이션 인자는 상수식이어야 해서 메서드가 아니라 상수 이어붙이기로 쓴다.
 *
 * <p><b>계약: 자기만의 Spring 컨텍스트를 만드는 테스트만</b> 이 URL 을 선언한다. 컨텍스트가
 * 갈리는 조건은 {@code @MockBean}·{@code @SpringBootTest(classes=…​/properties=…​)}·
 * {@code @TestPropertySource} 중 하나라도 기본과 다른 것이다.
 *
 * <p>{@code BaseIntegrationTest} 계열은 {@link SharedDatabaseLanes} 가 정한 DB 몇 벌(첫 벌은 {@code application-test.yml} 의
 * {@code testdb})에 나뉘어 벌마다 컨텍스트 하나를 공유한다. 그 하위 클래스가 {@code @MockBean}·
 * {@code @TestPropertySource} 나 롤백 해제로 자기 컨텍스트가 필요하면 이 URL 도 함께 선언하되,
 * 같은 조건의 클래스끼리 같은 이름({@link #ROLLBACK_OFF} 등)을 써서 컨텍스트를 나눠 쓴다.
 * ⛔ 컨텍스트를 바꿀 이유가 없는 하위 클래스에는 붙이지 말 것, 클래스마다 제 이름을 짓지 말 것 —
 * 캐시 키가 갈려 부팅이 클래스 수만큼 일어난다.
 *
 * <p>이 갈래가 없으면 컨텍스트 전부가 {@code testdb} 하나를 {@code ddl-auto=create-drop} 으로
 * 공유해, 뒤에 뜨는 컨텍스트가 먼저 뜬 컨텍스트의 스키마를 지운다.
 */
public final class TestDatabases {

    /** {@code spring.datasource.url} 앞부분. 뒤에 유일한 DB 이름과 {@link #OPTIONS} 를 잇는다. */
    public static final String OWN = "spring.datasource.url=jdbc:h2:mem:";

    /**
     * {@code application-test.yml} 과 같은 H2 옵션. {@code DATABASE_TO_LOWER=TRUE} 는 unquoted
     * identifier 를 lowercase 로 저장해 prod PostgreSQL 과 맞추는 것이라, 빠지면 native SQL 이
     * 매칭에 실패한다.
     */
    public static final String OPTIONS =
            ";DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;LOCK_TIMEOUT=30000"
                    + ";INIT=CREATE SCHEMA IF NOT EXISTS \"public\"";

    /**
     * 롤백을 끈({@code NOT_SUPPORTED}) 테스트들이 함께 쓰는 DB 이름. 이름이 같아야 컨텍스트 캐시 키가 같아 부팅을 한 번만
     * 치른다 — 대신 커밋된 행이 그 클래스들 사이에 남으니, 각자 자기 Universe·id 범위 안의 행만 단언한다.
     */
    public static final String ROLLBACK_OFF = "rollback-off";

    private TestDatabases() {
    }
}
