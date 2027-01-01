package com.daquv.quvi;

import com.daquv.quvi.entity.Document;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.repository.DocumentRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import java.util.List;

import static com.daquv.quvi.entity.LayerVersion.MAIN_BRANCH_NAME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — get-or-create 로 만들어지는 두 키는 DB 가 중복을 거부한다. 이중화의 두
 * 프로세스(또는 한 프로세스의 두 요청)가 "없음" 을 동시에 보고 각자 INSERT 해도 한 쪽만 남는다.
 *
 * <p>중복이 생기면 손해가 그 행 하나로 끝나지 않는다는 게 이 잠금의 이유다. 두 조회가 모두
 * 단건 반환({@code Optional})이라, 중복이 한 번 생긴 순간부터 — origin 은 그 이름의 재등록이
 * 영구 차단되고, layer_version 은 그 DbSource 의 main 조회가 통째로 실패해 SL 이 죽는다.
 *
 * <p>잠그는 대상은 <b>스키마</b>다. 제약의 정본은 Liquibase changeset 이지만 테스트 스키마는
 * 엔티티에서 생성되므로, 엔티티 선언이 빠지면 이 제약은 테스트에서 존재하지 않는 것이 된다 —
 * 실제로 처음 도입됐을 때 그 상태였다. 두 정의가 어긋나면 여기서 깨진다.
 */
@DisplayName("다중 인스턴스 중복 행 가드 (UNIQUE)")
class MultiInstanceUniquenessGuardTest extends BaseUniverseIntegrationTest {

    private static final Integer DB_CONN_ID = 990601;

    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private DocumentRepository documentRepository;
    @Autowired private EntityManager em;

    private LayerVersion mainCommit(int version) {
        return LayerVersion.builder()
                .universeId(universeIdFor(DB_CONN_ID))
                .version(version)
                .branchName(MAIN_BRANCH_NAME)
                .status(LayerVersionStatus.ACTIVE)
                .createdBy("tester")
                .build();
    }

    @Test
    @DisplayName("같은 (연결, Branch, version) 커밋 둘은 거부된다 — max+1 을 동시에 읽은 경우")
    void duplicateLayerVersionIsRejected() {
        versionRepository.saveAndFlush(mainCommit(7));

        assertThatThrownBy(() -> versionRepository.saveAndFlush(mainCommit(7)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("version 이 다르면 통과한다 — 제약이 잠그는 건 같은 번호의 중복뿐")
    void differentVersionIsAllowed() {
        versionRepository.saveAndFlush(mainCommit(7));
        versionRepository.saveAndFlush(mainCommit(8));

        em.flush();
        assertThat(versionRepository.findByUniverseIdAndBranchNameOrderByVersionDesc(
                universeIdFor(DB_CONN_ID), MAIN_BRANCH_NAME)).hasSize(2);
    }

    @Test
    @DisplayName("같은 (연결, 이름) 문서 둘은 거부된다 — 이름이 곧 agent 가 문서를 짚는 손잡이라")
    void duplicateDocumentIsRejected() {
        documentRepository.saveAndFlush(document("sales_2026.csv"));

        assertThatThrownBy(() -> documentRepository.saveAndFlush(document("sales_2026.csv")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("이름이 다르면 통과한다")
    void differentDocumentNameIsAllowed() {
        documentRepository.saveAndFlush(document("sales_2026.csv"));
        documentRepository.saveAndFlush(document("sales_2027.csv"));

        em.flush();
        assertThat(documentRepository.findByUniverseIdAndName(universeIdFor(DB_CONN_ID.longValue()), "sales_2027.csv"))
                .isPresent();
    }

    private Document document(String name) {
        return Document.builder()
                .universeId(universeIdFor(DB_CONN_ID.longValue()))
                .name(name)
                .build();
    }

    @Override
    protected List<Integer> connectionIdsUnderTest() {
        return List.of(990601);
    }
}
