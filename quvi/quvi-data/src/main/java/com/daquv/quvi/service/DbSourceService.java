package com.daquv.quvi.service;

import com.daquv.quvi.service.universe.UniverseService;

import com.daquv.quvi.dto.dbsource.DbSourceResponseDto;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.converter.DbSecretConverter;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.VersionItem;
import com.daquv.quvi.service.checkpoint.VersionItemKind;
import com.daquv.quvi.service.checkpoint.VersionState;
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.SalesforceService;
import com.daquv.quvi.service.sql.ExecuteAsSettingService;
import com.daquv.quvi.service.sql.WriteSettingService;
import com.daquv.quvi.service.sql.JdbcDialectConfig;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import com.daquv.quvi.util.CatalogIdentifiers;
import com.daquv.quvi.util.DbSourceDisplay;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteDataSourceFactory;
import com.daquv.quvi.service.sl.manifest.ActiveMainManifestCache;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DbSourceService {

    /** 접속 대상을 바꾼 편집이 비밀번호를 싣지 않았을 때 — 저장 병합과 테스트 병합이 같은 문구를 쓴다. */
    public static final String RETYPE_PASSWORD = "접속 대상(host·port·database)을 바꾸면 비밀번호를 다시 입력해야 합니다.";

    /** 응답이 비밀번호 대신 싣는 값 — 편집 화면이 이 값을 그대로 돌려보내면 비밀번호를 바꾸지 않은 것이다. */
    public static final String MASKED_PASSWORD = "****";

    private final DbSourceRepository dbSourceRepository;
    private final CheckpointVersionService versions;
    private final SettingService settingService;
    private final BigQueryService bigQueryService;
    private final SalesforceService salesforceService;
    private final UniverseService universeService;
    private final JdbcTemplateResolver jdbcTemplateResolver;
    // Query Guard execute 전용 DataSource 팩토리 — 동일하게 quvi.query-guard.enabled 게이트라 ObjectProvider 참조.
    private final ObjectProvider<QueryGuardExecuteDataSourceFactory> queryGuardExecuteDataSourceFactoryProvider;
    private final ActiveMainManifestCache activeMainManifestCache;
    private final ExecuteAsSettingService executeAsSettings;
    private final WriteSettingService writeSettings;

    /**
     * userId 로 매핑된 DbSource — status 를 보지 않는다. 좌표만 필요한 호출자용이다: 캐시 정리,
     * 권한 대조처럼 비활성이어도 같은 답이어야 하는 자리.
     * <p>⚠️ 이 DbSource 로 <b>SQL 을 보낼</b> 거라면 {@link #getActiveDbSourceByUserId} 를 쓴다.
     */
    public Optional<DbSource> getDbSourceByUserId(String userId) {
        Long universeId = settingService.universeIdOf(userId);
        return universeId == null ? Optional.empty()
                : universeService.findSoleDbConnectionForUniverse(universeId);
    }

    /**
     * 실행 경로용 해석. 매핑이 없으면 빈 Optional(호출자가 자기 문구로 처리), 매핑은 있는데 비활성이면
     * <b>던진다</b> — "DbSource 없음"과 "운영자가 내려둠"은 운영자가 다르게 대응해야 하는 상태라 같은
     * 신호로 뭉개지 않는다.
     * <p>이 경계를 거치지 않는 실행 경로가 남아도(체크포인트 복원처럼 id 로 다시 여는 경로) 실제
     * DbSource 를 여는 지점들이 같은 판정을 한 번 더 한다 — 여기는 좋은 메시지를 주는 층이고, 강제는
     * 그쪽이 한다.
     */
    public Optional<DbSource> getActiveDbSourceByUserId(String userId) {
        Optional<DbSource> conn = getDbSourceByUserId(userId);
        if (conn.isPresent() && !conn.get().isActive()) {
            throw new BusinessException(ExceptionMessage.DB_CONNECTION_INACTIVE);
        }
        return conn;
    }

    /**
     * 이 turn 의 <b>기본</b> DbSource — 소스를 하나도 안 짚은 실행이 설 좌표다. Universe 가 소스를
     * 하나만 들었으면 그것, 아니면 Universe 의 첫 DB 소스.
     *
     * <p>실행 경로를 {@link #getActiveDbSourceByUserId} 하나로 세우면 <b>다중 소스 Universe 에서
     * 기동 자체가 막힌다</b> — 저쪽은 답이 하나뿐일 때만 답하므로 소스가 둘이면 빈 값이고, 호출자는 그걸
     * "DB Source이 없다"로 읽는다. 좌표가 행에 박히는 자리가 아니라 일단 어디로든 보내야 하는 자리는 여기다.
     *
     * <p>status 를 보지 않는다 — 비활성 DbSource 도 그대로 돌려준다. 거절은 실제로 연결을 여는 지점이 한다.
     *
     * <p>좌표는 인자 {@code universeId} 에서만 푼다 — 사용자의 <b>지금</b> Universe 를 다시 읽지 않는다.
     * 체크포인트 재개·Gold SQL 확인처럼 호출자의 Universe 가 사용자의 현재 Universe 와 다를 수 있고, 다시 읽으면
     * Universe·Branch 는 옛 범위인데 DbSource 만 새 범위를 가리킨 채 에러 없이 돈다.
     *
     * @return Universe 가 DB 소스를 하나도 안 묶었으면 빈 Optional
     */
    public Optional<DbSource> defaultDbSourceForTurn(String userId, Long universeId) {
        // 여기서 비활성을 던지면 소스가 하나뿐인 Universe 에서만 운영 채널이 기동조차 못 한다(소스가 여럿이면
        // 첫 소스를 검사 없이 돌려주므로) — DbSource 를 읽지도 않는 편집·정비까지 막힌다.
        Optional<DbSource> sole = universeService.findSoleDbConnectionForUniverse(universeId);
        return sole.isPresent() ? sole : universeService.defaultDbConnectionForUniverse(universeId);
    }

    /** 범위를 호출자가 따로 알 필요가 없는 자리용 — 사용자의 유효 설정에서 범위를 푼다. */
    public Optional<DbSource> defaultDbSourceForTurn(String userId) {
        return defaultDbSourceForTurn(userId, settingService.universeIdOf(userId));
    }

    /**
     * 같은 좌표를 binding id 로 — <b>기본 좌표에서 돈 SQL 을 저장하는 자리</b>가 그 사실을 행에 남길 때
     * 쓴다. 유도가 아니라 지목이므로, 저장물이 나중에 다른 소스로 새지 않는다.
     *
     * @return 좌표를 못 정했거나 그 DbSource 가 이 범위에 묶여 있지 않으면 {@code null}
     */
    public Long defaultBindingIdForTurn(String userId) {
        Long universeId = settingService.universeIdOf(userId);
        return defaultDbSourceForTurn(userId, universeId)
                .map(conn -> universeService.universeSourceIdFor(universeId, conn.getId()))
                .orElse(null);
    }

    /**
     * 화면이 <b>지목한</b> 소스를 이 사용자의 좌표로 받아들인다 — 그 사용자의 범위가 묶은 binding 일 때만.
     *
     * <p>지목을 connectionId 가 아니라 binding 으로 받는 이유가 이 검증이다: binding 은 자기가 속한
     * Universe 를 들고 있어 호출자 범위와 대조할 수 있지만, connectionId 는 카탈로그 전역 값이라
     * 대조할 대상이 없다 — 그래서 그 형태로 받으면 범위 밖 DB 를 읽는 통로가 된다.
     *
     * @throws BusinessException 범위 밖 binding(403) · DbSource 가 지워짐(404) · 비활성(409)
     */
    public DbSource designatedDbSource(String userId, Long universeSourceId) {
        requireOwnBinding(userId, universeSourceId);
        return designatedDbSource(universeSourceId);
    }

    private DbSource designatedDbSource(Long universeSourceId) {
        DbSource connection = universeService.dbConnectionForBinding(universeSourceId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "지목한 DB Source 를 찾을 수 없습니다."));
        if (!connection.isActive()) {
            throw new BusinessException(ExceptionMessage.DB_CONNECTION_INACTIVE);
        }
        return connection;
    }

    /**
     * 저장물이 박은 좌표의 소스 — 이름을 풀어 보관할 때 쓴다. 비활성이어도 준다: 이름 해소는 Semantic Layer 와 그 소스의
     * 방언만 읽고 DB 에 닿지 않으므로, 비활성 소스의 저장물도 고칠 수 있고 고친 문장은 풀어 보관된다.
     *
     * @return 연결을 찾지 못하면 빈 Optional
     * @throws BusinessException 범위 밖 binding(403)
     */
    public Optional<DbSource> dbSourceOfBinding(String userId, Long universeSourceId) {
        requireOwnBinding(userId, universeSourceId);
        return universeService.dbConnectionForBinding(universeSourceId);
    }

    /**
     * {@link #dbSourceOfBinding(String, Long)} 를 호출자가 정한 Universe 로 푼다 — 비활성이어도 준다.
     *
     * @return 연결을 찾지 못하면 빈 Optional
     * @throws BusinessException 범위 밖 binding(403)
     */
    public Optional<DbSource> dbSourceOfBinding(Long universeId, Long universeSourceId) {
        requireBindingIn(universeId, universeSourceId);
        return universeService.dbConnectionForBinding(universeSourceId);
    }

    /**
     * 지목이 있으면 그 소스, 없으면 기본 좌표. 지목을 <b>고를 수 있는</b> 화면이 쓴다.
     *
     * @return 지목도 없고 범위가 DB 소스를 하나도 안 묶었으면 빈 Optional
     */
    public Optional<DbSource> dbSourceForTurn(String userId, Long universeSourceId) {
        return universeSourceId == null
                ? defaultDbSourceForTurn(userId)
                : Optional.of(designatedDbSource(userId, universeSourceId));
    }

    /**
     * {@link #dbSourceForTurn(String, Long)} 를 호출자가 정한 Universe 로 푼다 — 사용자의 지금 Universe 를 읽지 않는다.
     * 보고서처럼 저장물이 제 Universe 를 들고 있고 그 소유자가 그 뒤 다른 Universe 로 옮겨졌을 수 있는 자리용이다.
     *
     * @throws BusinessException 범위 밖 binding(403) · DbSource 가 지워짐(404) · 비활성(409)
     */
    public Optional<DbSource> dbSourceForTurn(String userId, Long universeId, Long universeSourceId) {
        if (universeSourceId == null) {
            return defaultDbSourceForTurn(userId, universeId);
        }
        requireBindingIn(universeId, universeSourceId);
        return Optional.of(designatedDbSource(universeSourceId));
    }

    /**
     * 같은 해석을 binding id 로 — 지목한 소스에서 돈 SQL 을 저장하는 자리가 그 사실을 행에 남길 때 쓴다.
     * 지목이 없으면 {@link #defaultBindingIdForTurn} 과 같다.
     *
     * @throws BusinessException 범위 밖 binding(403)
     */
    public Long bindingIdForTurn(String userId, Long universeSourceId) {
        if (universeSourceId == null) {
            return defaultBindingIdForTurn(userId);
        }
        // 기록은 범위만 본다 — 비활성 소스도 그대로 남긴다. 비활성 거절은 연결을 여는 자리 몫이고, 여기서 거절하면
        // report dataset·Data Endpoint 처럼 상태를 보지 않고 남기는 저장 자리와 규칙이 갈린다.
        requireOwnBinding(userId, universeSourceId);
        return universeSourceId;
    }

    private void requireOwnBinding(String userId, Long universeSourceId) {
        requireBindingIn(settingService.universeIdOf(userId), universeSourceId);
    }

    private void requireBindingIn(Long universeId, Long universeSourceId) {
        if (universeId == null
                || !universeId.equals(universeService.universeIdOfBinding(universeSourceId))) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
    }

    /**
     * 행에 남을 좌표 — 지목한 소스, 없으면 범위가 든 DB 소스가 하나일 때 그 소스, 아니면 {@code null}(비워 둔다). 기본 좌표는
     * 실행의 출발점일 뿐 기록하지 않는다: 소스가 여럿인 범위에서 첫 소스를 박으면 나중 실행이 거부되지 않고 엉뚱한 소스에서
     * 성공한다.
     */
    public Long savedCoordinateForTurn(String userId, Long universeSourceId) {
        if (universeSourceId != null) {
            return bindingIdForTurn(userId, universeSourceId);
        }
        return universeService.findSoleDbBindingIdForUniverse(settingService.universeIdOf(userId));
    }

    public Optional<DbSource> findById(Long id) {
        return dbSourceRepository.findById(id);
    }

    /**
     * DbSource 목록 조회 — 비활성 포함 전체. 비활성 DbSource 를 되살릴 수 있는 <b>유일한</b> 표면이므로
     * (DbSource 는 파기되지 않고 비활성화만 된다) 여기서 status 로 거르지 않는다.
     */
    public List<DbSourceResponseDto> getConnections(String userId) {
        return toResponseDtos(dbSourceRepository.findAll(), userId);
    }

    /**
     * 활성 DbSource 만. 새 작업의 대상을 고르는 자리(질의 대상 선택)가 쓴다.
     * <p>status 판정을 쿼리로 내리지 않고 {@link DbSource#isActive()} 로 거르는 것은 의도다 —
     * 실행 게이트와 목록 필터가 같은 규칙을 쓰게 만드는 유일한 방법이다. DbSource 테이블은 배포당
     * 수십 행 규모라 전건 적재가 문제되지 않는다.
     */
    public List<DbSourceResponseDto> getActiveConnections(String userId) {
        return toResponseDtos(
                dbSourceRepository.findAll().stream().filter(DbSource::isActive).toList(),
                userId);
    }

    /**
     * {@link #getActiveConnections} 를 호출자의 Universe 가 묶은 DbSource 로 좁힌 것 — System Admin 이 아닌 사람의
     * 목록이다. 응답이 접속 좌표(host·port·database·계정)를 실으므로, 좁히지 않으면 남의 Universe 가 어느 DB 에 어느
     * 계정으로 붙는지가 그대로 보인다.
     *
     * @return Universe 에 서 있지 않으면 빈 목록
     */
    public List<DbSourceResponseDto> getActiveConnectionsInOwnUniverse(String userId) {
        Long universeId = settingService.universeIdOf(userId);
        if (universeId == null) {
            return List.of();
        }
        Set<Long> bound = Set.copyOf(universeService.dbSourceIdsOf(universeId));
        return toResponseDtos(
                dbSourceRepository.findAll().stream()
                        .filter(DbSource::isActive)
                        .filter(conn -> bound.contains(conn.getId()))
                        .toList(),
                userId);
    }

    /**
     * 연결 id → 표시 라벨. <b>전 카탈로그를 함께 놓고</b> 만든다 — 겹치는 좌표를 가르는 일이 목록 범위에
     * 좌우되면, 활성만 보는 화면과 전체를 보는 화면에서 같은 연결이 다르게 불린다.
     *
     * <p>라벨을 소비처가 다시 조합하지 않게 하려고 공개한다. 접속에는 쓰지 않는다.
     */
    public Map<Long, String> labelsByConnectionId() {
        return labelsOf(dbSourceRepository.findAll());
    }

    /**
     * {@link #labelsByConnectionId} 의 계산 — 이 서비스를 주입할 수 없는 자리(순환)가 같은 카탈로그
     * 판정을 쓰게 한다. {@code all} 은 카탈로그 전체여야 한다.
     */
    public static Map<Long, String> labelsOf(List<DbSource> all) {
        List<String> labels = DbSourceDisplay.labels(
                all.stream().map(DbSourceService::coordinateOf).toList());
        Map<Long, String> byId = new LinkedHashMap<>();
        for (int i = 0; i < all.size(); i++) {
            byId.put(all.get(i).getId(), labels.get(i));
        }
        return byId;
    }

    private List<DbSourceResponseDto> toResponseDtos(List<DbSource> connections, String userId) {
        Long mappedDbId = getMappedDbId(userId);
        Map<Long, String> labels = labelsByConnectionId();
        List<DbSourceResponseDto> dtos = new ArrayList<>(connections.size());
        for (DbSource conn : connections) {
            dtos.add(convertToResponseDto(conn, Objects.equals(conn.getId(), mappedDbId),
                    labels.get(conn.getId())));
        }
        return dtos;
    }

    /**
     * DbSource 생성 — <b>DbSource 만 만든다.</b>
     *
     * <p>Universe 는 조립({@code UniverseCrudService.create})으로만 태어난다. 여기서 Universe 를 얹으면, 그
     * DbSource 를 포함해 조립한 두 번째 Universe 가 서는 순간 첫 번째는 아무도 안 쓰는데 소스를 더할 수도 없는
     * 죽은 Universe 로 남는다.
     */
    @Transactional
    public DbSourceResponseDto createConnection(DbSource newConnection) {
        // 요청 본문이 엔티티로 바로 묶이므로 실려 온 id 를 지우지 않으면 save 가 그 DbSource 에 병합해 수정 규칙을 우회한다.
        newConnection.setId(null);
        if (newConnection.getConnectionType() == null) {
            newConnection.setConnectionType(ConnectionType.JDBC);
        }
        if (newConnection.getStatus() == null) {
            newConnection.setStatus(DbSource.STATUS_ACTIVE);
        }
        validateReachable(newConnection);
        List<String> warnings = validateCatalogQualifier(newConnection);
        normalizeFilePathCoordinate(newConnection);
        normalizeOracleSid(newConnection);
        normalizeSalesforceCoordinate(newConnection);
        DbSource saved = dbSourceRepository.save(newConnection);
        versions.record(versionItem(saved), null, versionState(saved));
        log.info("DbSource 생성 완료: dbConnectionId={}", saved.getId());
        DbSourceResponseDto response = convertToResponseDto(saved, false);
        response.setWarnings(warnings);
        return response;
    }

    // 운영자의 다시 저장이 평문 행을 암호문으로, 옛 키 행을 지금 키로 바꾸는 유일한 길이다(SEC-A3, SEC-I6) — 그런데 바뀐 칸이
    // 없으면 쓰지 않는다(복호된 값끼리 견준다). 그래서 저장된 값이 지금 키가 아니면 비밀번호 칸을 직접 다시 봉인해 덮는다.
    // 암호화가 꺼져 있으면 봉인해도 표시가 없고, 열 수 없는 값은 그대로 남으므로 덮지 않는다.
    private void resealStoredPassword(Long id) {
        String stored = dbSourceRepository.findStoredPassword(id);
        if (stored == null || stored.isEmpty()) {
            return;
        }
        String resealed = DbSecretConverter.reseal(stored);
        if (!stored.equals(resealed)) {
            dbSourceRepository.overwriteStoredPassword(id, resealed);
        }
    }

    @Transactional
    public DbSourceResponseDto updateConnection(String userId, Long connectionId,
            DbSource updatedConnection) {
        DbSource existingConn = dbSourceRepository.findById(connectionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        Map<String, Object> before = versionState(existingConn);
        String previousPw = existingConn.dbUserPwAsStored();
        // 보내지 않은 연결 방식은 저장된 값 그대로다 — 직접 연결로 되돌리는 기본값은 등록에만 있다. 같은 대상 판정보다
        // 먼저 채워야 위임 연결이 "대상이 바뀌었다" 로 읽혀 비밀번호를 다시 묻지 않는다.
        if (updatedConnection.getConnectionType() == null) {
            updatedConnection.setConnectionType(existingConn.getConnectionType());
        }

        normalizeSalesforceCoordinate(updatedConnection);
        // 비밀번호가 비어있거나 마스킹 값이면 기존 비밀번호 유지 — 같은 접속 대상일 때만
        String newPw = updatedConnection.getDbUserPw();
        boolean keepStoredPw = keepsStoredPassword(newPw);
        // 파일 경로가 좌표면 자격증명 칸은 저장 전에 비워진다 — 새 좌표로 갈 비밀번호가 없으니 다시 묻지 않는다.
        // 물으면 운영자는 곧 버려질 비밀번호를 쳐야 경로를 바꿀 수 있다.
        if (keepStoredPw && !updatedConnection.usesFilePathCoordinate()
                && !existingConn.sameTarget(updatedConnection)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, RETYPE_PASSWORD);
        }
        String effectivePw = keepStoredPw ? existingConn.dbUserPwAsStored() : newPw;

        // 업데이트
        existingConn.setDbType(updatedConnection.getDbType());
        existingConn.setConnectionType(updatedConnection.getConnectionType());
        existingConn.setHost(updatedConnection.getHost());
        existingConn.setPort(updatedConnection.getPort());
        existingConn.setDatabaseName(updatedConnection.getDatabaseName());
        existingConn.setDbUserId(updatedConnection.getDbUserId());
        existingConn.setDbUserPw(effectivePw);
        existingConn.setSchemaName(updatedConnection.getSchemaName());
        existingConn.setSid(updatedConnection.getSid());
        // null/blank = "이번 요청이 지정하지 않음" → 기존 값 유지. 접속 정보만 담은 부분 갱신이
        // 활성 여부를 뒤집으면 안 된다 — 함정: 무조건 덮어쓰면 status 를 안 실은 편집 한 번이
        // DbSource 를 목록에서 사라지게 하고도 질의는 계속 나간다. 활성/비활성 전환은
        // 전용 경로(deactivate/activate)가 소유한다. 비밀번호가 마스킹 값/공백일 때 기존 값으로
        // 폴백하는 위 규약과 같은 취지다.
        if (updatedConnection.getStatus() != null && !updatedConnection.getStatus().isBlank()) {
            existingConn.setStatus(updatedConnection.getStatus());
        }

        validateReachable(existingConn);
        List<String> warnings = validateCatalogQualifier(existingConn);
        executeAsSettings.rejectEditThatStrandsSetting(existingConn);
        writeSettings.rejectEditThatStrandsSetting(existingConn);
        normalizeFilePathCoordinate(existingConn);
        normalizeOracleSid(existingConn);
        normalizeSalesforceCoordinate(existingConn);
        DbSource saved = dbSourceRepository.save(existingConn);
        resealStoredPassword(saved.getId());
        // 보낸 값(effectivePw)이 아니라 저장된 값끼리 견준다 — 파일 경로 좌표는 저장 전에 비밀번호를 비우므로, 보낸 값으로
        // 재면 지운 비밀번호는 안 바뀐 것으로, 버려진 비밀번호는 바뀐 것으로 남는다.
        versions.record(versionItem(saved), before, versionState(saved),
                Objects.equals(previousPw, saved.dbUserPwAsStored()) ? Set.of() : Set.of("password"), null);
        // schema/host/credential 등 변경분이 SQL 실행 경로에 반영되도록 캐시된 DataSource 풀을 전부 evict.
        // 커밋 이후로 미뤄 재캐싱 TOCTOU(evict~commit 사이 옛 값 재캐싱)를 막는다.
        evictConnectionPoolsAfterCommit(connectionId);

        Long mappedDbId = getMappedDbId(userId);
        boolean isMapped = Objects.equals(saved.getId(), mappedDbId);
        DbSourceResponseDto response = convertToResponseDto(saved, isMapped);
        response.setWarnings(warnings);
        return response;
    }

    /**
     * 도달 불가한 (dialect, transport) 조합을 <b>저장 시점에</b> 거부한다. 드라이버가 반입되지 않은
     * dialect 를 직결로 고르면 URL 도 드라이버 클래스도 조립할 수 없는데, 그 실패를 실행 경로까지
     * 미루면 저장은 성공하고 첫 질의에서 터진다 — 잘못 고른 운영자가 아니라 질의한 사용자가 비용을
     * 문다. catalog 한정자가 이미 쓰는 fail-loud 규약을 같은 domain 안에서 맞춘 것이다.
     * <p>해당 dialect 를 gateway 위임(PROXY)으로 바꾸면 그대로 쓸 수 있으므로 메시지로 안내한다.
     */
    public static void validateReachable(DbSource conn) {
        if (conn.isReachable()) {
            return;
        }
        if (conn.getDbType() == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "DB 종류(dialect)가 지정되지 않았습니다. 연결 방식과 관계없이 DB 종류가 있어야 저장할 수 있습니다.");
        }
        // 배포처가 공급하는 드라이버는 반입 요청이 아니라 "여기에 넣으라"가 답이다.
        String jar = JdbcDialectConfig.runtimeDriverJar(conn.getDbType());
        if (jar != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    conn.getDbType() + " 직접 연결(JDBC) 드라이버가 이 인스턴스에 없습니다. " + jar
                    + " 를 드라이버 폴더(/app/drivers — .env 의 QUVI_JDBC_DRIVER_DIR)에 넣고 quvi 를 재기동하거나,"
                    + " 연결 방식을 프록시 위임(PROXY)로 바꾸세요.");
        }
        throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                conn.getDbType() + " 는 직접 연결(JDBC) 드라이버가 이 배포에 포함돼 있지 않아 직접 연결할 수"
                + " 없습니다. 연결 방식을 프록시 위임(PROXY)로 바꾸거나, 드라이버 반입을 요청하세요.");
    }

    /**
     * 직결 Salesforce 는 host 칸(instance 주소)이 좌표다 — https 는 적지 않아도 되므로 떼어 두고, 쓰지 않는 port·schema·SID 칸은
     * 비운다. schema 가 남으면 Semantic Table 이름 앞에 붙어 SOQL 이 못 읽는 {@code schema.Account} 가 된다. database 칸은 JWT bearer
     * 의 사용자 이름이라 남긴다(비었으면 client credentials 다).
     * 같은 대상 판정보다 먼저 부른다 — 안 그러면 {@code https://} 를 붙여 보낸 같은 주소가 다른 대상으로 읽혀 secret 을 다시 묻는다.
     */
    public static void normalizeSalesforceCoordinate(DbSource conn) {
        if (conn.getDbType() != DbType.SALESFORCE || conn.isProxy()) {
            return;
        }
        String host = conn.getHost() == null ? null : conn.getHost().strip();
        if (host != null) {
            if (host.regionMatches(true, 0, "https://", 0, "https://".length())) {
                host = host.substring("https://".length());
            }
            while (host.endsWith("/")) {
                host = host.substring(0, host.length() - 1);
            }
        }
        conn.setHost(host == null || host.isEmpty() ? null : host);
        conn.setPort(null);
        conn.setDatabaseName(conn.getDatabaseName() == null || conn.getDatabaseName().isBlank()
                ? null : conn.getDatabaseName().strip());
        conn.setSchemaName(null);
        conn.setSid(null);
    }

    /**
     * 파일 기반 dialect 는 접속 좌표가 파일 경로 하나다. 경로는 database 이름 슬롯에 싣고 주소·포트·
     * 자격증명 슬롯은 비운다 — Oracle 이 SID 를 쓸 때 Service Name 슬롯을 비우는 것과 같은 규칙이고,
     * 근거도 같다(무시되는 stale 값이 남으면 조회·편집 시 "무엇으로 붙는지"가 애매해진다).
     * <p>경로가 비어 있으면 거부한다 — 좌표가 통째로 없는 DbSource 이라 저장할 의미가 없다.
     */
    private void normalizeFilePathCoordinate(DbSource conn) {
        if (!conn.usesFilePathCoordinate()) {
            return;
        }
        String path = conn.getDatabaseName();
        if (path == null || path.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    conn.getDbType() + " 연결은 데이터베이스 파일 경로가 필요합니다. Database 칸에 quvi 가 읽을 수"
                    + " 있는 파일 경로를 입력하세요.");
        }
        conn.setDatabaseName(path.trim());
        conn.setHost(null);
        conn.setPort(null);
        conn.setDbUserId(null);
        conn.setDbUserPw(null);
    }

    /**
     * PROXY+3part(BigQuery/Snowflake/Databricks) DbSource 의 databaseName이 catalog 한정자로 자동 유도되므로
     * (SlVersionSerializer), 채워져 있다면 유효 식별자여야 한다. "Custom API" 같은 표시 label이 들어가면
     * 깨진 3-part를 방출하는데 이 조합은 silent라 저장 시점에 fail-loud로 잡는다.
     * <p>비우는 것은 <b>거부하지 않는다</b> — 빈 catalog는 "gateway가
     * self-qualify"라는 정당한 설정이다. 다만 gateway가 3-part를 기대하는데 모르고 비운 경우 질의 시점
     * silent 실패가 나므로, 이 조합에 한해 저장은 통과시키고 저장 응답에 경고 코드를 돌려준다 — 서버 로그에만
     * 남기면 저장한 운영자는 첫 질의가 실패할 때까지 모른다.
     * 그 외 DbSource(JDBC/BigQuery-SDK 등)은 검증 대상 아님.
     *
     * @return 저장 응답에 실을 경고 코드. 없으면 빈 목록
     */
    private List<String> validateCatalogQualifier(DbSource conn) {
        if (!conn.usesProxyCatalogQualifier()) {
            return List.of();
        }
        String catalog = conn.getDatabaseName();
        if (catalog == null || catalog.isBlank()) {
            // 비움 = gateway self-qualify 가정 — 저장은 허용하되, 3-part 기대 gateway에서 헤매지
            // 않도록 advisory 경고. 정상적으로 self-qualify하는 배포에도 뜨지만 config-time 1회라 무해.
            log.warn("PROXY+{} 연결(host={})에 Database(catalog)가 비어 있어 완전 한정(3-part)이 안 됩니다."
                    + " gateway가 완전 한정을 기대하면 Database를 채우세요. gateway가 자기 catalog로 session 을"
                    + " 스코프(self-qualify)하면 비워도 정상입니다. 현재 catalog 미한정(2-part)으로 방출됩니다.",
                    conn.getDbType(), conn.getHost());
            return List.of(DbSourceResponseDto.WARNING_CATALOG_UNQUALIFIED);
        }
        if (!CatalogIdentifiers.isValid(catalog)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "PROXY BigQuery/Snowflake/Databricks 연결의 Database(catalog)는 유효한 식별자여야 합니다"
                    + " (공백·특수문자 불가). 비우면 catalog 미한정(2-part).");
        }
        return List.of();
    }

    /**
     * Oracle SID/Service Name 은 접속 서술자의 <b>같은 슬롯</b>을 채우는 상호 배타적 인코딩이다
     * (sid → {@code @host:port:sid}, databaseName → {@code @host:port/service}). URL 빌더가 sid 우선이라
     * 둘 다 채워도 접속 동작은 결정적이지만, databaseName 에 <b>무시되는 stale 값</b>이 남아 조회/편집 시
     * "둘 중 뭐로 붙는지" 애매해진다. SID 를 쓰는 Oracle DbSource 는 databaseName 을 비워, "SID 접속"임을
     * 데이터로 명확히 한다(단일 진실). UI(TUI/web)도 SID 를 "Service Name 대신"으로 안내하므로 의미가 일치.
     * <p>Oracle 이 아니면 sid 를 비운다 — 다른 dialect 는 이 슬롯을 읽지 않으므로, Oracle 에서 dialect 를 바꾼
     * 편집이 남긴 sid 는 무엇으로도 쓰이지 않는 stale 값이다. Oracle 인데 sid 가 비어 있으면 아무것도 하지 않는다.
     */
    private void normalizeOracleSid(DbSource conn) {
        if (conn.getDbType() != DbType.ORACLE) {
            conn.setSid(null);
            return;
        }
        String sid = conn.getSid();
        if (sid == null || sid.isBlank()) {
            return;
        }
        if (conn.getDatabaseName() != null && !conn.getDatabaseName().isBlank()) {
            log.info("Oracle 연결(host={}) SID 지정 → Service Name(databaseName='{}')은 접속에 쓰이지 않으므로 비웁니다.",
                    conn.getHost(), conn.getDatabaseName());
            conn.setDatabaseName(null);
        }
    }

    /**
     * DbSource 를 비활성화한다 — <b>파기가 아니다.</b> DbSource 도, 그 파생물(semantic layer 전 version·테스트·
     * 튜닝 데이터)도, 사용자 매핑도 그대로 남고 실행 경로만 닫힌다. 되살리면 있던 자리로
     * 그대로 돌아온다.
     *
     * <p>앱에는 DbSource 를 물리적으로 지우는 경로가 없다. 운영자가 "이 DB Source 를 더는 쓰지 말라"고
     * 결정하는 것과 그 DbSource 에 쌓인 작업물을 통째로 버리는 것은 다른 일인데, 하나의 액션으로 묶여
     * 있으면 전자를 하려던 사람이 후자를 하게 된다. 대가는 회수되지 않는 저장 공간이고, 그건
     * 되돌릴 수 없는 파기보다 싼 값으로 본 것이다.
     *
     * <p>풀 evict 가 필요한 이유는 stale 값 때문이 아니라 <b>커넥션을 붙들고 있지 않기 위해서</b>다 —
     * 더는 쓰지 말라는 결정이 고객 DB 에 열린 유휴 커넥션을 남기면 안 된다.
     */
    @Transactional
    public DbSourceResponseDto deactivateConnection(String userId, Long connectionId) {
        DbSource saved = setStatus(connectionId, DbSource.STATUS_DEACTIVE);
        evictConnectionPoolsAfterCommit(connectionId);
        log.info("DbSource 비활성화: dbConnectionId={}", connectionId);
        return convertToResponseDto(saved, Objects.equals(saved.getId(), getMappedDbId(userId)));
    }

    /**
     * 비활성 DbSource 를 되살린다. 매핑도 파생물도 비활성화 때 건드리지 않았으므로 복원할 것이 없다.
     * <p>풀 evict 를 하지 않는 것은 의도다 — 비활성인 동안에는 실행 게이트가 풀 생성을 거부하므로
     * 되살릴 시점에 캐시된 풀이 존재할 수 없다.
     */
    @Transactional
    public DbSourceResponseDto activateConnection(String userId, Long connectionId) {
        DbSource saved = setStatus(connectionId, DbSource.STATUS_ACTIVE);
        log.info("DbSource 활성화: dbConnectionId={}", connectionId);
        return convertToResponseDto(saved, Objects.equals(saved.getId(), getMappedDbId(userId)));
    }

    private DbSource setStatus(Long connectionId, String status) {
        DbSource conn = dbSourceRepository.findById(connectionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        Map<String, Object> before = versionState(conn);
        conn.setStatus(status);
        DbSource saved = dbSourceRepository.save(conn);
        versions.record(versionItem(saved), before, versionState(saved));
        return saved;
    }

    private VersionItem versionItem(DbSource conn) {
        String label = labelsByConnectionId().getOrDefault(conn.getId(), "#" + conn.getId());
        return VersionItem.of(VersionItemKind.DB_SOURCE, "db:" + conn.getId(), label);
    }

    // 비밀번호는 싣지 않는다 — 바뀌었는지만 따로 남는다.
    static Map<String, Object> versionState(DbSource c) {
        return VersionState.of("dbType", c.getDbType() == null ? null : c.getDbType().name(),
                "connectionType", c.getConnectionType() == null ? null : c.getConnectionType().name(),
                "host", c.getHost(), "port", c.getPort(), "databaseName", c.getDatabaseName(),
                "schemaName", c.getSchemaName(), "sid", c.getSid(), "dbUserId", c.getDbUserId(),
                "status", c.getStatus());
    }

    /** {@link #versionState} 의 역 — 비밀번호 칸은 비어 있다. */
    public static DbSource fromVersionState(Map<String, Object> state) {
        return DbSource.builder()
                .dbType(state.get("dbType") == null ? null : DbType.valueOf(String.valueOf(state.get("dbType"))))
                .connectionType(state.get("connectionType") == null ? null
                        : ConnectionType.valueOf(String.valueOf(state.get("connectionType"))))
                .host(textOf(state.get("host")))
                .port(state.get("port") instanceof Number n ? n.intValue() : null)
                .databaseName(textOf(state.get("databaseName")))
                .schemaName(textOf(state.get("schemaName")))
                .sid(textOf(state.get("sid")))
                .dbUserId(textOf(state.get("dbUserId")))
                .status(textOf(state.get("status")))
                .build();
    }

    /**
     * 비밀번호 없이 보낸 {@code target} 모습을 {@link #updateConnection} 이 {@link #RETYPE_PASSWORD} 로 거절하는가 — 되돌리기는
     * 비밀값을 보내지 않으므로(옛 값을 돌리지 않는다) 비밀번호가 가는 곳이 지금과 다른 모습은 되돌릴 수 없다. 판정은
     * {@link #updateConnection} 의 병합과 같아야 한다: 바꾸면 되돌릴 수 있다고 보이고 거절되는 건이 다시 생긴다.
     */
    public static boolean revertNeedsPassword(Map<String, Object> current, Map<String, Object> target) {
        DbSource now = fromVersionState(current);
        DbSource wanted = fromVersionState(target);
        if (wanted.getConnectionType() == null) {
            wanted.setConnectionType(now.getConnectionType());
        }
        return !wanted.usesFilePathCoordinate() && !now.sameTarget(wanted);
    }

    /** 편집분의 비밀번호가 "바꾸지 않음"(비었거나 마스킹 값)인가 — 저장 병합과 테스트 병합이 같은 판정을 쓴다. */
    public static boolean keepsStoredPassword(String pw) {
        return pw == null || pw.isBlank() || MASKED_PASSWORD.equals(pw);
    }

    private static String textOf(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    /**
     * connection 수정·비활성화로 캐싱된 풀을 evict 하되, 실행을 <b>트랜잭션 커밋 이후</b>로 미룬다.
     * evict 를 커밋 전(메서드 본문 안)에서 하면 TOCTOU 창이 생긴다: evict 로 풀을 비운 직후부터
     * 이 트랜잭션 commit 사이에 다른 스레드가 같은 connection 으로 SQL 을 실행하면 cache miss 로 풀을
     * 재생성하는데, 이때 읽히는 건 <b>아직 커밋 안 된 옛 값</b>이라 stale 풀이 다시 캐싱되고 그 풀은 다시
     * evict 되지 않아 버그가 재현된다. afterCommit 으로 옮기면 재생성 시점에 이미 새 값이 커밋돼 있다.
     * 트랜잭션이 rollback 되면 evict 자체를 건너뛰어 멀쩡한 풀을 헛되이 close 하지도 않는다.
     *
     * <p>활성 트랜잭션이 없으면(비트랜잭션 호출·단위 테스트) 즉시 evict 하는 fallback.
     */
    private void evictConnectionPoolsAfterCommit(Long connectionId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    evictConnectionPools(connectionId);
                }
            });
        } else {
            evictConnectionPools(connectionId);
        }
    }

    /**
     * connection 수정·비활성화 시 그 connection 으로 캐싱된 모든 DataSource/클라이언트 풀을 evict 한다.
     * 캐시된 풀은 생성 시점의 schema(search_path/USE/defaultSchema)·host·credential 을 config 에
     * baked-in 하므로, evict 하지 않으면 변경 후에도 옛 풀이 재사용돼 SQL 이 stale schema/host 로 붙는다
     * (introspection 은 schema 를 명시 쿼리 파라미터로 넘겨 정상이라 비대칭이 관측된다).
     *
     * <p>evict 는 각 풀을 {@code close()} 하므로 그 순간 해당 connection 으로 in-flight 중인 쿼리가 있으면
     * 실패할 수 있으나, connection 수정·비활성화는 드문 admin 작업이고 stale 결과보다 즉시 close 가 안전하다.
     * 호출 타이밍(커밋 이후)은 {@link #evictConnectionPoolsAfterCommit(Long)} 이 책임진다.
     * Query Guard 팩토리는 {@code quvi.query-guard.enabled=false} 면 bean 미등록이라 {@code ObjectProvider} 로 null-safe.
     */
    private void evictConnectionPools(Long connectionId) {
        jdbcTemplateResolver.evictCache(connectionId);
        bigQueryService.evictCache(connectionId);
        salesforceService.evictCache(connectionId);
        queryGuardExecuteDataSourceFactoryProvider.ifAvailable(f -> f.evict(connectionId));
        // main manifest 도 이 연결의 dialect·schema 를 싣고 있다 — versionId 가 그대로라 자연 만료되지 않는다.
        activeMainManifestCache.invalidateAll();
    }

    private Long getMappedDbId(String userId) {
        Long universeId = settingService.universeIdOf(userId);
        return universeId == null ? null : universeService.findSoleDbConnectionIdForUniverse(universeId);
    }

    private DbSourceResponseDto convertToResponseDto(DbSource conn, boolean isMapped) {
        // 한 줄을 이 소스만으로 조합하면 목록이 부르는 이름과 달라진다 — 카탈로그 판정에서 꺼낸다.
        String label = labelsByConnectionId().getOrDefault(conn.getId(), DbSourceDisplay.url(coordinateOf(conn)));
        return convertToResponseDto(conn, isMapped, label);
    }

    public static DbSourceDisplay.Coordinate coordinateOf(DbSource conn) {
        return new DbSourceDisplay.Coordinate(conn.getDbType(), conn.getHost(), conn.getPort(),
                conn.getDatabaseName(), conn.getSid(), conn.getSchemaName());
    }

    private DbSourceResponseDto convertToResponseDto(DbSource conn, boolean isMapped, String label) {
        return DbSourceResponseDto.builder()
                .id(conn.getId())
                .label(label)
                .dbType(conn.getDbType())
                .connectionType(conn.getConnectionType())
                .host(conn.getHost())
                .port(conn.getPort())
                .databaseName(conn.getDatabaseName())
                .dbUserId(conn.getDbUserId())
                .dbUserPw(conn.dbUserPwAsStored() != null ? MASKED_PASSWORD : null)
                .schemaName(conn.getSchemaName())
                .sid(conn.getSid())
                .status(conn.getStatus())
                .active(conn.isActive())
                .isMappedToCurrentUser(isMapped)
                .build();
    }
}
