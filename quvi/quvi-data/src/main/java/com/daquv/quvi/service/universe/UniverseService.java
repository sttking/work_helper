package com.daquv.quvi.service.universe;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import lombok.RequiredArgsConstructor;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UniverseService {

    private final UniverseRepository universeRepository;
    private final UniverseSourceRepository universeSourceRepository;
    private final DbSourceRepository dbConnectionRepository;

    /**
     * 이 DbSource 를 쓰는 Universe — <b>되짚기</b>다. 호출자가 물리 접속만 들고 그 접속이 어느
     * Universe 것인지 알 길이 없을 때의 최후 수단이다({@code AccessShapingService} 가 사용자 Universe 로
     * 못 풀었을 때 여기로 내려온다). 사용자를 들고 있으면 {@code SettingService.universeIdOf} 가 먼저다 —
     * 되짚기는 사용자의 Universe 를 맞힌다는 보장이 없다.
     *
     * <p><b>함정</b>: {@code /universe} 는 같은 DbSource 위에 Universe 를 둘 이상 세우는 것을 허용한다
     * (소스 집합에 UNIQUE 가 없다. 같은 소스 위에 다른 모델링이 앉는 것이 정상이다). 그때 이
     * 질문에는 답이 없어 던진다 — 아무 것이나 고르면 다른 Universe 의 Access Rule 으로 셰이핑된다.
     *
     * @return binding 이 없으면 null — 카탈로그에만 앉아 있는 DbSource 이라 anchor 가 없다
     */
    public Long universeIdForDbConnection(Long dbConnectionId) {
        if (dbConnectionId == null) return null;
        List<Long> universeIds = universeIdsForDbConnection(dbConnectionId);
        if (universeIds.isEmpty()) return null;
        if (universeIds.size() > 1) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 DbSource 를 Universe " + universeIds.size()
                            + " 개가 씁니다 — 되짚기로는 지목할 수 없습니다. dbConnectionId=" + dbConnectionId);
        }
        return universeIds.get(0);
    }

    // "없는 Universe" 응답을 만드는 유일한 자리 — 경로마다 문구·상태 코드를 따로 쓰면 같은 사건이 화면마다 다른 오류로 보인다.
    public static BusinessException notFound(Long universeId) {
        return new BusinessException(ExceptionMessage.NOT_FOUND, "Universe 를 찾을 수 없습니다: " + universeId);
    }

    /**
     * 수집 결과를 쓰는 트랜잭션 안에서 부른다 — 해체 중이거나 이미 없는 Universe 면 던져 그 쓰기를 되돌린다.
     *
     * <p>계약: Universe 행을 커밋까지 잠가 해체 표시가 이 커밋을 기다리므로, 통과한 쓰기는 뒤이은 해체 단계가 보고 지운다. 배정도 이
     * 행을 기다리므로 많이 쓰는 트랜잭션은 다 쓰고 flush 한 뒤 부른다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireNotDissolving(Long universeId) {
        Universe universe = universeRepository.lockForCollectionWrite(universeId)
                .orElseThrow(() -> notFound(universeId));
        if (universe.isDeleting()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "해체 중인 Universe 입니다: " + universeId);
        }
    }

    public List<Universe> listAll() {
        return universeRepository.findAll(Sort.by(Sort.Direction.ASC, "name"));
    }

    /** @return 없는 id 면 null — 지워진 Universe 를 가리키는 옛 행이 있어도 표시일 뿐이라 던지지 않는다 */
    public String nameOf(Long universeId) {
        if (universeId == null) return null;
        return universeRepository.findById(universeId).map(Universe::getName).orElse(null);
    }

    /**
     * 목록 화면이 한 페이지의 이름을 한 번에 묻는 자리.
     *
     * <p>함정: 반환 맵은 <b>null 키 조회와 null 값</b>을 견뎌야 한다 — 호출부는 Universe 없는 행의
     * id(=null)를 그대로 {@code get()} 에 넣고, 이름도 null 일 수 있다. {@code Map.of()} 는
     * {@code get(null)} 에, {@code Collectors.toMap} 은 null 값에 NPE 다.
     */
    public Map<Long, String> namesOf(Collection<Long> universeIds) {
        Map<Long, String> names = new HashMap<>();
        if (universeIds == null) return names;
        List<Long> ids = universeIds.stream().filter(Objects::nonNull).distinct().toList();
        if (!ids.isEmpty()) {
            universeRepository.findByUniverseIdIn(ids)
                    .forEach(u -> names.putIfAbsent(u.getUniverseId(), u.getName()));
        }
        return names;
    }

    /**
     * 이 Universe 가 든 유일한 DB binding 의 id — semantic table 이 소스 좌표로 저장하는 값이다.
     *
     * <p><b>함정</b>: 이 값과 {@link #soleDbConnectionIdForUniverse} 가 돌려주는 값은 둘 다
     * {@code Long} 인데 가리키는 것이 다르다(binding 이냐 물리 DbSource 이냐). 바꿔 쓰면 컴파일도 되고
     * 저장도 되며, 엉뚱한 행을 가리킨 채 질의가 빈 결과를 낼 때에야 드러난다.
     */
    public Long soleDbBindingIdForUniverse(Long universeId) {
        return soleDbBinding(universeId).getUniverseSourceId();
    }

    /**
     * 이 Universe 가 든 유일한 DB 소스의 물리 DbSource id — dialect·RLS 처럼 접속 정보가 필요한 자리용.
     *
     * <p>version 에서 DbSource 를 꺼낼 때 {@code LayerVersion.dbConnectionId} 를 읽지 말고 이걸 쓴다. 그
     * 컬럼은 anchor 이전이 끝나면 사라진다.
     */
    public Long soleDbConnectionIdForUniverse(Long universeId) {
        return soleDbBinding(universeId).getSourceId();
    }

    /** 이 Universe 가 DB 소스를 둘 이상 드는가 — 기본 좌표로 고를 수 없는 자리를 가른다. */
    public boolean holdsSeveralDbSources(Long universeId) {
        return dbBindings(universeId).size() > 1;
    }

    /**
     * 위와 같은 값이되 유도가 안 되면 던지는 대신 {@code null} 을 준다 — anchor 가 없거나, 묶인 DB
     * 소스가 0 개거나, 2 개 이상이라 지목이 필요할 때.
     *
     * <p>둘로 나눈 이유: <b>쓰기 경로</b>는 틀린 좌표가 행에 박히면 질의가 빈 결과를 낼 때에야
     * 드러나므로 그 자리에서 던져야 하고, <b>읽기 경로</b>(export 기본 schema, 라벨 캐시 적재)는
     * 좌표를 못 구해도 그것 때문에 실패하면 안 된다 — 못 구했다는 사실을 값으로 받아 degrade 한다.
     */
    public Long findSoleDbConnectionIdForUniverse(Long universeId) {
        return soleDbBindingOrEmpty(universeId).map(UniverseSource::getSourceId).orElse(null);
    }

    /**
     * {@link #soleDbBindingIdForUniverse} 의 degrade 판 — 지목이 필요하면 {@code null}. 저장물에 실행
     * 좌표를 박는 자리가 쓴다: 소스가 하나면 그것이 정답이고, 여럿이면 유도가 아니라 <b>지목</b>이
     * 필요하므로 채우지 않는다(아무거나 넣으면 다음 실행부터 조용히 다른 DB 로 간다).
     */
    public Long findSoleDbBindingIdForUniverse(Long universeId) {
        return soleDbBindingOrEmpty(universeId).map(UniverseSource::getUniverseSourceId).orElse(null);
    }

    /** binding 이 매달린 Universe — 저장된 좌표가 자기 Universe 것인지 확인하는 자리용. 없으면 null. */
    public Long universeIdOfBinding(Long universeSourceId) {
        if (universeSourceId == null) return null;
        return universeSourceRepository.findById(universeSourceId)
                .map(UniverseSource::getUniverseId)
                .orElse(null);
    }

    /**
     * 계약: DB 소스가 <b>정확히 하나</b>일 때만 답하고, 0 개(부트스트랩·백필을 안 탄 Universe)나
     * 2 개 이상이면 던진다. 2 개 이상에서 조용히 첫 번째를 고르면 엉뚱한 소스를 가리킨 채 저장되고
     * 그 오류는 질의가 빈 결과를 낼 때에야 드러난다. 0 개에서 {@code null} 을 돌려주면 NOT NULL
     * 위반이 대신 터지는데, 그 메시지는 무엇이 없는지 말해 주지 않는다.
     */
    private UniverseSource soleDbBinding(Long universeId) {
        if (universeId == null) {
            throw new IllegalStateException(
                    "Universe anchor 가 없다 — 백필·부트스트랩을 안 탄 행이라 소스를 유도할 수 없다");
        }
        List<UniverseSource> dbSources = dbBindings(universeId);
        return soleOf(dbSources).orElseThrow(() -> dbSources.isEmpty()
                ? new IllegalStateException(
                        "Universe " + universeId + " 가 DB Source 를 하나도 안 묶었다 — 가리킬 DB Source 가 없다")
                : new IllegalStateException(
                        "Universe " + universeId + " 는 DB Source 를 " + dbSources.size() + " 개 든다 —"
                                + " DB Source 를 유도할 수 없으므로 호출자가 지목해야 한다"));
    }

    private Optional<UniverseSource> soleDbBindingOrEmpty(Long universeId) {
        return soleOf(dbBindings(universeId));
    }

    // "정확히 하나일 때만" 규칙이 사는 유일한 자리 — 던지는 판과 빈 값 판이 같은 규칙을 공유한다.
    private static Optional<UniverseSource> soleOf(List<UniverseSource> dbSources) {
        return dbSources.size() == 1 ? Optional.of(dbSources.get(0)) : Optional.empty();
    }

    private List<UniverseSource> dbBindings(Long universeId) {
        if (universeId == null) return List.of();
        return universeSourceRepository
                .findByUniverseIdAndSourceKindOrderByUniverseSourceIdAsc(universeId, UniverseSourceKind.DB);
    }

    /**
     * 이 Universe 의 <b>기본</b> DbSource — 소스가 여럿일 때 "어느 소스인지 아직 안 정해진" 자리가 쓴다:
     * semantic table 을 하나도 안 짚은 문장, 프롬프트가 보여 줄 기본 문법, 화면의 기본 좌표.
     *
     * <p>{@link #findSoleDbConnectionForUniverse} 와 나뉜 이유: 저쪽은 <b>답이 하나뿐일 때만</b>
     * 답한다(둘 이상이면 빈 값). 좌표가 행에 박히는 자리는 그 엄격함이 맞고, 기본값이면 되는 자리는
     * 여기다. 섞어 쓰면 엉뚱한 소스가 조용히 저장된다.
     *
     * @return 묶인 DB 소스가 없으면 빈 Optional
     */
    public Optional<DbSource> defaultDbConnectionForUniverse(Long universeId) {
        return dbBindings(universeId).stream().findFirst()
                .map(UniverseSource::getSourceId)
                .flatMap(dbConnectionRepository::findById);
    }

    /**
     * 파서에 줄 방언 힌트 — {@link #defaultDbConnectionForUniverse 기본 소스}에서 푼다. DB 소스가 없거나
     * 방언이 비면 null 이고, 호출자는 방언 없이(또는 자기 기본값으로) 파싱한다. 힌트일 뿐이라 행에 좌표로 남기지 말 것.
     *
     * <p><b>함정</b>: 유일할 때만 답하는 해석({@link #findSoleDbConnectionForUniverse} 등)으로 바꾸지 말 것 —
     * 소스를 여럿 든 범위에서 힌트가 사라지거나 예외가 나, 이 힌트로 도는 백그라운드 인덱스 build 가
     * 조용히 거친 추출로 떨어지거나 통째로 죽는다. 기본 소스는 범위의 수명 내내 같아 힌트로 흔들리지 않는다.
     */
    public String dialectHintForUniverse(Long universeId) {
        DbSource conn = defaultDbConnectionForUniverse(universeId).orElse(null);
        if (conn == null) return null;
        String dialect = conn.resolveDialect();
        return (dialect == null || dialect.isBlank()) ? null : dialect;
    }

    /**
     * 좌표가 id 가 아니라 접속 정보 자체로 필요한 자리용 — 유도가 안 되면 빈 Optional.
     * "설정에 DbSource 가 안 걸렸다"와 "Universe 가 DB 소스를 지목 못 한다"를 호출자가 같게 다루던
     * 자리(DbSource 가 Setting 에 직접 매달려 있던 시절의 {@code null})를 그대로 잇는다.
     */
    public Optional<DbSource> findSoleDbConnectionForUniverse(Long universeId) {
        Long connectionId = findSoleDbConnectionIdForUniverse(universeId);
        return connectionId == null ? Optional.empty() : dbConnectionRepository.findById(connectionId);
    }

    /**
     * 이 Universe 안에서 그 DbSource 를 든 binding 의 id.
     *
     * @return 그 Universe 가 그 DbSource 를 안 묶었으면 {@code null} — 좌표로 쓸 수 없다
     */
    public Long universeSourceIdFor(Long universeId, Long dbConnectionId) {
        if (universeId == null || dbConnectionId == null) return null;
        return universeSourceRepository
                .findByUniverseIdAndSourceKindAndSourceId(universeId, UniverseSourceKind.DB, dbConnectionId)
                .map(UniverseSource::getUniverseSourceId)
                .orElse(null);
    }

    /** 저장된 그대로의 DbSource — 호출자가 든 사본이 그 사이 수정·비활성화됐을 수 있는 자리용. */
    public Optional<DbSource> storedDbConnection(Long dbConnectionId) {
        if (dbConnectionId == null) return Optional.empty();
        return dbConnectionRepository.findById(dbConnectionId);
    }

    /**
     * binding 하나가 가리키는 DbSource — 문장이 갈 곳을 참조 semantic table 에서 푼 뒤 그것을 실행 자원으로
     * 바꾸는 자리용.
     *
     * @return binding 이 없거나 DB 소스가 아니거나 DbSource 가 지워졌으면 빈 Optional
     */
    public Optional<DbSource> dbConnectionForBinding(Long universeSourceId) {
        if (universeSourceId == null) return Optional.empty();
        return universeSourceRepository.findById(universeSourceId)
                .filter(binding -> binding.getSourceKind() == UniverseSourceKind.DB)
                .map(UniverseSource::getSourceId)
                .flatMap(dbConnectionRepository::findById);
    }

    /** 이 DbSource 를 쓰는 Universe 들 — 비어 있으면 카탈로그에만 앉아 있는 DbSource 이다. */
    public List<Long> universeIdsForDbConnection(Long dbConnectionId) {
        if (dbConnectionId == null) return List.of();
        return universeSourceRepository
                .findAllBySourceKindAndSourceId(UniverseSourceKind.DB, dbConnectionId)
                .stream().map(UniverseSource::getUniverseId).toList();
    }

    /** 이 Universe 가 쓰는 DB 소스 id — 순서는 묶인 순서다. */
    public List<Long> dbSourceIdsOf(Long universeId) {
        return dbBindings(universeId).stream().map(UniverseSource::getSourceId).toList();
    }

    /**
     * 이 Universe 가 그 DB 소스를 쓰게 한다 — <b>조립 시점에만</b> 부른다. semantic table 이 이 binding 을
     * 좌표로 들므로 선 뒤에 빼면 그것들이 통째로 dangling 이 된다.
     */
    @Transactional
    public void bindDbSource(Long universeId, Long dbConnectionId) {
        if (universeId == null || dbConnectionId == null) return;
        if (universeSourceRepository
                .findByUniverseIdAndSourceKindAndSourceId(universeId, UniverseSourceKind.DB, dbConnectionId)
                .isPresent()) {
            return;
        }
        universeSourceRepository.save(UniverseSource.builder()
                .universeId(universeId)
                .sourceKind(UniverseSourceKind.DB)
                .sourceId(dbConnectionId)
                .build());
    }
}
