package com.daquv.quvi.service.savedsql;

import com.daquv.quvi.service.user.UserDeletionParticipant;
import java.util.List;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.mcp.server.McpDataEndpointStore;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Data Endpoint 가 든 저장 SQL 은 그 endpoint 와만 살고 진다. DB 화면의 저장 SQL 목록에 뜨지 않고 그 화면으로
 * 고치거나 지울 수 없으며, 보고서 정리가 지우지 않는다. 주인의 계정이 지워지면 endpoint 칸·소유자 색인과 함께 지워진다 — MCP 서버가
 * 꺼진 배포에서도. 허용 값 목록이 컬럼 한도를 넘어도 그대로 읽힌다.
 *
 * Rule: MSF-IR8
 */
class EndpointSavedSqlIsolationIntegrationTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 910_601L;

    @Autowired private SavedSqlBindingService savedSqlBindingService;
    @Autowired private SavedSqlService savedSqlService;
    @Autowired private SavedSqlRepository bookmarkRepository;
    @Autowired private UserRepository quviUserRepository;
    @Autowired private McpDataEndpointStore endpointStore;
    @Autowired private List<UserDeletionParticipant> participants;
    @PersistenceContext private EntityManager em;

    @Test
    void endpointSqlStaysOutOfTheDbScreenAndOutOfReportCleanup() {
        stand("endpoint-owner");
        Long id = savedSqlBindingService.saveEndpointSql("endpoint-owner", null, "지점별 매출",
                "SELECT 1 FROM t WHERE b = '{{branch}}'", "[]");
        em.flush();

        assertThat(savedSqlService.list("endpoint-owner")).as("DB 화면 목록에 뜨지 않는다").isEmpty();
        assertThatThrownBy(() -> savedSqlService.delete(id, "endpoint-owner"))
                .as("DB 화면으로 지울 수 없다").isInstanceOf(BusinessException.class);
        savedSqlBindingService.deleteInternal(id, "endpoint-owner", 1L);
        em.flush();

        assertThat(savedSqlBindingService.endpointSql(id, "endpoint-owner")).as("보고서 정리가 지우지 않는다").isPresent();
        assertThat(savedSqlBindingService.endpointSql(id, "someone-else")).as("남에게는 없다").isEmpty();
    }

    // 이 test profile 은 MCP 서버가 꺼져 있다 — 꺼진 배포에서도 켜져 있던 동안 만든 칸이 남지 않아야 한다.
    @Test
    void endpointAndItsSqlGoWithItsOwnersAccount() {
        stand("endpoint-leaver");
        stand("endpoint-stayer");
        Long id = savedSqlBindingService.saveEndpointSql("endpoint-leaver", null, "q", "SELECT 1", "[]");
        String endpointId = endpointStore.create("endpoint-leaver", "q", id).endpointId();
        Long otherId = savedSqlBindingService.saveEndpointSql("endpoint-stayer", null, "q", "SELECT 2", "[]");
        String otherEndpointId = endpointStore.create("endpoint-stayer", "q", otherId).endpointId();
        em.flush();

        participants.forEach(p -> p.purgeForUserDeletion("endpoint-leaver"));
        em.flush();

        assertThat(bookmarkRepository.findById(id)).isEmpty();
        assertThat(endpointStore.load(endpointId, "endpoint-leaver")).as("endpoint 칸도 함께 간다").isEmpty();
        assertThat(endpointStore.count("endpoint-leaver")).as("같은 id 의 새 계정이 승계할 색인이 남지 않는다").isZero();
        assertThat(endpointStore.load(otherEndpointId, "endpoint-stayer")).as("남의 endpoint 는 그대로다").isPresent();
        assertThat(bookmarkRepository.findById(otherId)).isPresent();
    }

    @Test
    void aValueListLongerThanTheColumnIsReadBackWhole() {
        stand("endpoint-long");
        String values = IntStream.range(0, 400).mapToObj(i -> "\"지점" + i + "\"").collect(Collectors.joining(","));
        String fields = "[{\"fieldName\":\"branch\",\"type\":\"STRING_ENUM\",\"originalValue\":\"지점0\",\"values\":["
                + values + "]}]";
        Long id = savedSqlBindingService.saveEndpointSql("endpoint-long", null, "q",
                "SELECT 1 FROM t WHERE b = '{{branch}}'", fields);
        em.flush();
        em.clear();

        assertThat(fields.getBytes(StandardCharsets.UTF_8).length).isGreaterThan(4000);
        assertThat(savedSqlBindingService.endpointSql(id, "endpoint-long").orElseThrow().formatFieldsJson())
                .isEqualTo(fields);
    }

    private void stand(String userId) {
        User user = quviUserRepository.findLive(userId)
                .orElseGet(() -> quviUserRepository.saveAndFlush(User.builder()
                        .userId(userId).userPwd("pw").userNm(userId).build()));
        user.assignUniverse(UNIVERSE);
        quviUserRepository.saveAndFlush(user);
        em.flush();
    }
}
