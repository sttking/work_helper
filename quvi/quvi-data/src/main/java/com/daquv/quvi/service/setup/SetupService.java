package com.daquv.quvi.service.setup;

import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.VersionSettingService;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.universe.UniverseConfigService;
import com.daquv.quvi.service.universe.UniverseCrudService;
import com.daquv.quvi.service.universe.UniverseService;

import com.daquv.quvi.dto.connectivity.ConnectivityTestResult;
import com.daquv.quvi.dto.sl.SlImportRequest;
import com.daquv.quvi.dto.setup.DataSourceSetupRequest;
import com.daquv.quvi.dto.setup.ContextRepairDto;
import com.daquv.quvi.dto.setup.SetupStateDto;
import com.daquv.quvi.dto.setup.SetupTableDto;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.config.bootstrap.SeedLoader;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.branch.SlBranchService;
import com.daquv.quvi.service.sl.io.SlImportService;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sql.ConnectionTester;
import com.daquv.quvi.util.DbSourceDisplay;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.util.Strings;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * 첫 이용자가 아무것도 없는 상태에서 질문할 수 있는 상태까지 가는 길.
 *
 * <p>이 서비스가 새로 만드는 규칙은 하나도 없다 — 이미 있는 조립·배정·들여오기·설정 쓰기를
 * <b>순서대로 묶는 것</b>이 전부다. 그래서 각 단계의 판정(범위 게이트·소스 활성·version 소유)은
 * 여기서 다시 재지 않고 원래 자리에 남는다.
 *
 * <p>진행 상태를 저장하지 않는 것이 계약이다({@link SetupStateDto}). "어디까지 왔나" 는
 * 언제나 지금 있는 것들로 판정한다.
 *
 * <p>여기 사는 판정은 하나다: 설치가 main 을 바꾸는 것은 <b>그 칸이 main 에서 아직 비어 있을 때뿐</b>이다.
 * 설치는 Editor 판정과 승인을 건너뛰고 병합하므로, 이 문은 배정만 있으면 누구나 부르는 표면이다 —
 * 칸이 찬 뒤에도 열려 있으면 운영 중인 범위의 main 이 승인 없이 바뀐다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SetupService {

    private final SettingService settingService;
    private final UniverseService universeService;
    private final UniverseCrudService universeCrudService;
    private final UniverseConfigService universeConfigService;
    private final DbSourceService dbConnectionService;
    private final ConnectionTester connectionTester;
    private final SlVersionService slVersionService;
    private final SlImportService slImportService;
    private final SlBranchService slBranchService;
    private final SlMergeService slMergeService;
    private final SlVersionQueryService slVersionQueryService;
    private final SemanticLayerService semanticLayerService;
    private final InformationSchemaService informationSchemaService;
    private final VersionSettingService versionSettingService;
    private final SeedLoader seedLoader;
    private final AgentCustomContextService agentCustomContextService;
    private final TransactionTemplate transaction;

    /** 화면이 "이게 맞나요" 로 되물을 때 보여주는 표본 크기. 전부 나열하면 확인이 아니라 목록이 된다. */
    private static final int SAMPLE_MODEL_COUNT = 3;

    /** 첫 들여오기가 타는 Branch 이름. 사람이 나중에 이력에서 보고 무엇인지 알 수 있어야 한다. */
    private static final String SETUP_BRANCH_NAME = "setup";

    /** domain 설명 memory 의 이름. 나중에 콘솔 목록에서 사람이 보고 무엇인지 알아야 한다. */
    private static final String DOMAIN_NOTE_TITLE = "이 데이터에 대하여";

    // ========================== 상태 ==========================

    @Transactional(readOnly = true)
    public SetupStateDto stateOf(String userId) {
        Long assignedId = settingService.assignedUniverseIdOf(userId);
        Long universeId = assignedId != null ? assignedId : settingService.deploymentDefaultUniverseId();
        if (universeId == null) {
            return SetupStateDto.builder()
                    .step(SetupStateDto.STEP_DATASOURCE)
                    .tables(List.of())
                    .build();
        }

        Optional<DbSource> source = universeService.defaultDbConnectionForUniverse(universeId);
        Long versionId = slVersionService.getMainVersionForUniverse(universeId).getVersionId();
        List<String> modelNames = semanticLayerService.getSemanticTables(versionId).stream()
                .map(model -> model.getName() != null ? model.getName() : model.getTableName())
                .toList();

        // context 결핍은 다른 무엇보다 먼저다 — 테이블도 semantic table 도 갖춘 범위가 첫 질문에서 죽는
        // 유일한 이유이고, 화면이 그것을 모르면 "준비 완료" 라고 말한 뒤 사용자를 죽는 질문으로
        // 보낸다.
        int contextMissing = Math.max(seedLoader.countMissingForUniverse(universeId), 0);
        boolean contextReady = contextMissing == 0;

        String step;
        if (assignedId == null) {
            // 배정은 없지만 배포 기본 범위에 서 있다. 그 범위는 운영자가 갖춘 것이고 그 배포의
            // 배정 없는 사용자 전원이 공유한다 — 여기서 남은 칸을 열면 각자가 남의 범위를 고친다.
            step = SetupStateDto.STEP_DONE;
        } else if (source.map(SetupService::lacksCoordinate).orElse(true)) {
            // 자리는 섰는데 붙을 좌표가 없다 — 접속 정보를 아직 못 받아 건너뛴 사람이 여기 온다.
            // 테이블도 첫 질문도 이 좌표 위에 서므로, 다른 무엇을 갖췄든 이것을 먼저 묻는다.
            step = SetupStateDto.STEP_DATASOURCE;
        } else if (modelNames.isEmpty()) {
            step = SetupStateDto.STEP_TABLES;
        } else if (!contextReady) {
            step = SetupStateDto.STEP_CONTEXT;
        } else {
            step = SetupStateDto.STEP_DONE;
        }

        return SetupStateDto.builder()
                .step(step)
                .completed(SetupStateDto.STEP_DONE.equals(step))
                .universeId(universeId)
                .universeName(universeService.nameOf(universeId))
                .connectionId(source.map(DbSource::getId).orElse(null))
                // 한 줄은 카탈로그가 정한다 — 이 소스의 좌표만으로 조합하면 같은 소스가 화면마다 다르게 불린다.
                .connectionLabel(source.map(conn -> dbConnectionService.labelsByConnectionId()
                        .getOrDefault(conn.getId(), DbSourceDisplay.url(DbSourceService.coordinateOf(conn))))
                        .orElse(null))
                .dbType(source.map(conn -> conn.getDbType() == null ? null : conn.getDbType().name()).orElse(null))
                .defaultSchema(source.map(DbSource::getSchemaName).orElse(null))
                .host(source.map(DbSource::getHost).orElse(null))
                .port(source.map(DbSource::getPort).orElse(null))
                .databaseName(source.map(DbSource::getDatabaseName).orElse(null))
                .sid(source.map(DbSource::getSid).orElse(null))
                .dbUserId(source.map(DbSource::getDbUserId).orElse(null))
                .versionId(versionId)
                .tableCount(modelNames.size())
                .tables(modelNames.stream().limit(SAMPLE_MODEL_COUNT).toList())
                .contextReady(contextReady)
                .contextMissing(contextMissing)
                .build();
    }

    // ========================== 1단계: DB Source ==========================

    /**
     * 연결이 실제로 서는지만 본다 — <b>아무것도 저장하지 않는다.</b> 화면이 "다음" 을 누르기 전에
     * 오타를 잡을 수 있어야 하고, 못 붙는 좌표로 범위가 서면 그 범위는 첫 질의에서야 죽는다.
     */
    public ConnectivityTestResult testDataSource(String userId, DataSourceSetupRequest request) {
        requireDataSourceStep(userId);
        // 고치러 되돌아온 사람의 비밀번호 칸은 비어 있다 — 저장값을 화면에 돌려주지 않기 때문이다.
        // 그 빈 값 그대로 재면 비밀번호를 안 바꾼 사람에게 "테스트는 실패하는데 저장은 되는" 화면이
        // 된다. 병합 오버로드가 저장 병합과 같은 규칙으로 채운다.
        return connectionTester.test(toConnection(request), standingConnectionId(userId), userId);
    }

    /**
     * 테스트도 저장({@link #connectDataSource})과 같은 사람만 부른다 — 테스트는 저장된 비밀번호를 실어 요청이 고른
     * 곳으로 접속하므로, 관문이 저장에만 있으면 설치하지 않는 사람이 그 비밀번호를 밖으로 보낼 수 있다.
     */
    private void requireDataSourceStep(String userId) {
        Long assigned = settingService.assignedUniverseIdOf(userId);
        if (assigned != null ? mainHasTables(assigned) || sourceServesAnotherUniverse(assigned)
                : settingService.universeIdOf(userId) != null) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "설치 중인 Universe 가 아닙니다 — 접속 정보는 운영자 콘솔에서 다룹니다.");
        }
        if (assigned != null) {
            requireRoleToRecoordinate(assigned);
        }
    }

    /** 이 사람이 이미 세운 소스의 id. 아직 아무것도 안 세웠으면 {@code null}. */
    private Long standingConnectionId(String userId) {
        Long universeId = settingService.assignedUniverseIdOf(userId);
        return universeId == null ? null
                : universeService.defaultDbConnectionForUniverse(universeId)
                        .map(DbSource::getId).orElse(null);
    }

    /**
     * DbSource 생성 → 범위 조립 → 자기 배정. 한 트랜잭션이라 <b>중간에서 멈추지 않는다</b> —
     * 갈라 두면 조립에 실패한 사람이 아무도 안 쓰는 DbSource 를 남긴다.
     *
     * <p>연결 테스트를 여기서 강제하지 않는 이유: 붙는 데 시간이 걸리는 고객사 망에서 등록 자체가
     * 막히면 되돌릴 방법이 없다. 대신 화면이 테스트를 먼저 권하고, 실패해도 진행은 사용자가 정한다
     * (TUI {@code /db} 의 "save anyway" 와 같은 판단).
     */
    @Transactional
    public SetupStateDto connectDataSource(String userId, DataSourceSetupRequest request) {
        Long assigned = settingService.assignedUniverseIdOf(userId);
        if (assigned != null) {
            return recoordinateDataSource(userId, assigned, request);
        }
        if (settingService.universeIdOf(userId) != null) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "이미 Universe 에 속해 있습니다 — DB Source 를 더하는 것은 System Admin 의 일입니다.");
        }
        Long connectionId = dbConnectionService.createConnection(toConnection(request)).getId();
        Universe universe = universeCrudService.createForFirstUser(
                userId, request.universeName(), List.of(connectionId));
        log.info("설치 흐름 DB Source 연결: userId={}, universeId={}, connectionId={}",
                userId, universe.getUniverseId(), connectionId);
        return stateOf(userId);
    }

    /**
     * 좌표를 잘못 넣어 테이블 칸에서 막힌 사람이 되돌아와 고치는 길. 등록을 강제하지 않는 대가로
     * 못 붙는 좌표가 저장될 수 있으므로({@link #connectDataSource}), 그 좌표를 고치는 길이 없으면
     * 첫 사용자는 자기가 만든 범위 안에 갇힌다 — 두 번째 조립은 System Admin 의 일이라 막혀 있다.
     *
     * <p><b>같은 DbSource 를 고쳐 쓴다.</b> 새로 만들어 묶으면 범위에 소스가 둘이 되고, 그중
     * 어느 것이 지금 좌표인지 화면도 질의도 못 고른다.
     *
     * <p>semantic table 이 하나라도 들어온 뒤에는 거절한다: 그 정의들은 이 좌표로 읽은 것이라, 좌표만 바꾸면
     * 가리키는 테이블이 없는 Semantic Layer 가 남는다. 그 뒤의 변경은 운영자 콘솔의 일이다.
     *
     * <p>함정: 비밀번호를 안 실은 요청은 접속 대상이 같을 때만 기존 값을 남긴다({@code DbSourceService.updateConnection}).
     * 화면은 저장된 비밀번호를 되돌려받지 못하므로, 안 그러면 이름 한 글자를 고치러 돌아오는 것만으로
     * 비밀번호가 지워진다. 대상을 바꾸면 비밀번호를 다시 받는다.
     */
    private SetupStateDto recoordinateDataSource(String userId, Long universeId,
            DataSourceSetupRequest request) {
        requireRoleToRecoordinate(universeId);
        if (mainHasTables(universeId)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "이미 테이블을 들여온 Universe 입니다 — 접속 정보 변경은 운영자 콘솔에서 합니다.");
        }
        DbSource source = universeService.defaultDbConnectionForUniverse(universeId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "이 Universe 에 묶인 DB Source 가 없습니다."));
        if (sourceServesAnotherUniverse(universeId)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "다른 Universe 도 쓰는 DB Source 입니다 — 접속 정보 변경은 운영자 콘솔에서 합니다.");
        }
        List<String> warnings = dbConnectionService.updateConnection(userId, source.getId(), toConnection(request))
                .getWarnings();
        // 이름이 그대로면 고치지 않는다 — 화면은 늘 이름을 함께 싣는데, 좌표가 빈 자리를 채우는 역할 없는 사람도 이 길을
        // 지나고 이름 고치기는 Universe Admin·System Admin 의 일이다(rename 이 잰다). 같은 이름 때문에 좌표 저장까지 거절되면 안 된다.
        String name = request.universeName();
        if (name == null || !name.trim().equals(universeService.nameOf(universeId))) {
            universeCrudService.rename(universeId, name);
        }
        log.info("설치 흐름 DB Source 좌표 수정: userId={}, universeId={}, connectionId={}",
                userId, universeId, source.getId());
        return stateOf(userId).toBuilder().warnings(warnings).build();
    }

    // 좌표가 이미 선 범위의 좌표 수정은 Universe Admin·System Admin 만 한다 — 역할 없는 사람의 자리는
    // 받는 것이라, 운영자가 세워 배정한 범위의 좌표를 그 사람이 고치면 그 범위의 질의가 고친 사람이
    // 고른 곳으로 간다. 좌표가 빈 자리를 채우는 것은 아직 첫 조립이다.
    private void requireRoleToRecoordinate(Long universeId) {
        boolean coordinated = universeService.defaultDbConnectionForUniverse(universeId)
                .map(source -> !lacksCoordinate(source))
                .orElse(false);
        if (coordinated && !AuthContext.hasUniverseAdminAccess()) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "이미 Universe 에 속해 있습니다 — 접속 정보 변경은 운영자의 일입니다.");
        }
    }

    private DbSource toConnection(DataSourceSetupRequest request) {
        if (request.dbType() == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "DB 종류를 골라주세요.");
        }
        // 접속 정보만 싣는다 — 연결 방식·활성 여부는 비워 둔다. 등록은 비운 값을 직결·활성으로 채우고
        // (gateway 위임은 배포 토폴로지의 결정이다), 좌표 수정은 저장된 값을 그대로 둔다. 여기서 채우면
        // 운영자가 비활성으로 돌리거나 위임으로 옮긴 DB Source 를 좌표 수정 한 번이 되돌린다.
        return DbSource.builder()
                .dbType(request.dbType())
                .host(Strings.blankToNull(request.host()))
                .port(request.port())
                .databaseName(Strings.blankToNull(request.databaseName()))
                .schemaName(Strings.blankToNull(request.schemaName()))
                .sid(Strings.blankToNull(request.sid()))
                .dbUserId(Strings.blankToNull(request.dbUserId()))
                .dbUserPw(request.dbUserPw())
                .build();
    }

    /** 직결로 붙을 수 있는 DB 종류만(SDK 포함). 붙을 수 없는 dialect 를 고르게 두면 등록 직후 거절된다. */
    public List<DbTypeOption> connectableDbTypes() {
        return Arrays.stream(DbType.values())
                .filter(DbSource::directlyReachable)
                .map(type -> new DbTypeOption(type.name(), type.toPromptLabel()))
                .toList();
    }

    /** @param value 저장되는 enum 이름. 화면은 {@code label} 만 보인다. */
    public record DbTypeOption(String value, String label) {
    }

    // ========================== 2단계: 테이블 ==========================

    /**
     * 이 사람의 기본 소스가 든 테이블 목록. 소스를 인자로 안 받는다 — 설치 시점의 범위는 소스를
     * 정확히 하나 들고 있고, 고를 것이 없는 자리에 선택지를 두면 화면이 그 값을 지어내야 한다.
     */
    @Transactional(readOnly = true)
    public List<SetupTableDto> tables(String userId) {
        DbSource source = requireSource(userId);
        if (lacksCoordinate(source)) {
            // 드라이버가 내는 원인 문자열("The connection attempt failed")은 무엇을 해야 하는지
            // 말해 주지 않는다 — 좌표가 비었다는 것은 여기서 알 수 있으므로 여기서 말한다.
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "접속 정보가 아직 없습니다 — 데이터베이스 연결 칸에서 채워주세요.");
        }
        return informationSchemaService.getTables(source.getId(), source.getSchemaName()).stream()
                .map(t -> new SetupTableDto(t.getTableName(), t.getComment()))
                .toList();
    }

    /**
     * 붙을 좌표가 아예 없는가 — <b>이름과 DB 종류만으로 세운 자리</b>가 여기 걸린다. 접속 정보를
     * 아직 못 받은 사람도 자리를 만들어 두고 언어모델부터 붙일 수 있어야 하는데(범위가 없으면
     * 언어모델 값을 쓸 곳이 없다), 그렇게 만든 자리는 테이블도 질의도 못 내보낸다.
     *
     * <p>파일 경로로 붙는 dialect 는 host 를 안 쓰고 경로가 좌표다 — 그쪽은 좌표가 비면 생성
     * 시점에 이미 거절되므로({@code DbSourceService}) 여기서는 참이 되지 않는다.
     */
    private static boolean lacksCoordinate(DbSource conn) {
        // BigQuery 의 좌표는 project(Database 칸)다 — host 는 private endpoint 를 쓸 때만 적는다.
        String coordinate = conn.usesFilePathCoordinate() || conn.isBigQuery()
                ? conn.getDatabaseName() : conn.getHost();
        return coordinate == null || coordinate.isBlank();
    }

    private DbSource requireSource(String userId) {
        Long universeId = settingService.assignedUniverseIdOf(userId);
        if (universeId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "DB Source 를 먼저 연결해주세요.");
        }
        return universeService.defaultDbConnectionForUniverse(universeId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "이 Universe 에 묶인 DB Source 가 없습니다."));
    }

    /**
     * 고른 테이블을 semantic table 로 들여온다. 좌표(어느 version·어느 소스)를 화면에서 안 받는 것이
     * 계약이다 — 설치 시점의 답은 하나뿐이고, 받으면 화면이 그 값을 지어내야 한다.
     *
     * <p><b>Branch 를 파서 들여온 뒤 병합한다.</b> 활성 main 은 직접 못 고치는 것이 Semantic Layer 의
     * 계약이고({@code VersionWriteGuard}), 설치라고 예외를 두면 그 예외가 곧 "main 에 직접 쓰는
     * 길이 있다" 는 선례가 된다. 대가는 커밋이 하나 더 생기는 것뿐인데, 그 커밋은 오히려 이력에
     * "설치 때 이만큼 들여왔다" 를 남긴다.
     *
     * <p>들여오기 자체는 {@code SlImportService} 가 한다. 여기서 다시 구현하면 나중에 그쪽이
     * 컬럼·주석·관계를 더 채울 때 설치로 들어온 범위만 빈약하게 남는다.
     */
    @Transactional
    public SetupStateDto importTables(String userId, List<String> tableNames, Map<String, String> tableComments,
                                      String domainNote) {
        if (tableNames == null || tableNames.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "테이블을 하나 이상 골라주세요.");
        }
        DbSource source = requireSource(userId);
        Long universeId = settingService.assignedUniverseIdOf(userId);
        if (mainHasTables(universeId)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "이미 테이블을 들여온 Universe 입니다 — 테이블 추가는 운영자 콘솔에서 Branch 를 만들어 합니다.");
        }

        // Branch 이름은 범위 안에서 유일해야 한다 — 테이블 들여오기와 언어모델 설정이 각자 설치 Branch 를
        // 파고, 병합된 Branch 행은 이력으로 남는다. 시각이 아니라 순번으로 붙이는 이유는 시각을 쓰면
        // 같은 초에 두 번 부른 경우가 여전히 충돌하기 때문이다.
        String branchName = nextSetupBranchName(universeId);
        // 설치는 아직 역할이 없는 사람이 자기 첫 범위를 세우는 자리라 Semantic Layer Editor 판정 밖이다.
        // 승인도 같다 — 그 범위에는 승인자가 아직 없고, 이 merge 는 PR 이 아니라 설치 이력이다.
        VersionWriteGuard.asInstallation(() -> !mainHasTables(universeId), () -> {
            LayerVersion branch = slBranchService.createBranchForUniverse(
                    universeId, branchName, "설치: 테이블 " + tableNames.size() + "개 들여오기", userId, null);
            // 목록 칸이 이미 받은 comment 를 실어 보낸다 — 없으면 들여오기가 schema 전체 목록을 다시 훑는다.
            slImportService.importFromDb(branch.getVersionId(), new SlImportRequest(
                    source.getId(), tableNames, source.getSchemaName(), source.readCatalog(), tableComments));
            writeDomainNote(branch.getVersionId(), domainNote);
            return slMergeService.merge(userId, branch.getVersionId());
        });

        log.info("설치 흐름 테이블 들여오기: userId={}, universeId={}, branch={}, tables={}",
                userId, universeId, branchName, tableNames.size());
        return stateOf(userId);
    }

    /**
     * "이 데이터는 무엇인가" 에 사용자가 쓴 문장을 그 범위의 <b>custom memory</b> 로 남긴다 —
     * 조건 없이 모든 질문에 실리는 자리다. 스키마만으로는 못 읽는 것(무엇을 하는 회사인지, 어느
     * 테이블이 실제로 쓰이는지, 이 domain 의 은어)이 여기 들어가야 첫 질문이 겉돌지 않는다.
     *
     * <p>테이블과 <b>같은 Branch</b>에 쓴다 — 갈라 두면 설치 이력이 두 커밋으로 쪼개지고, 두 번째가
     * 실패하면 "테이블은 들어갔는데 설명은 없는" 상태가 남는다.
     *
     * <p>비면 아무것도 안 만든다. 빈 memory 한 건은 모든 질문에 실리는 빈 지시가 된다.
     */
    private void writeDomainNote(Long versionId, String domainNote) {
        if (domainNote == null || domainNote.isBlank()) {
            return;
        }
        agentCustomContextService.createForOwnUniverseTrusted(
                AgentCustomContextKind.MEMORY, DOMAIN_NOTE_TITLE, domainNote.trim(), versionId);
    }

    /** 들여오기가 이미 일어났는가 — 좌표 수정과 테이블 들여오기가 같은 판정으로 닫힌다. */
    private boolean mainHasTables(Long universeId) {
        Long mainVersionId = slVersionService.getMainVersionForUniverse(universeId).getVersionId();
        return !semanticLayerService.getSemanticTables(mainVersionId).isEmpty();
    }

    // 설치 흐름의 좌표 수정은 자기 범위만 고친다 — 다른 범위도 묶은 소스를 고치면 그 범위의 질의가 고친 사람이 고른 곳으로 간다.
    private boolean sourceServesAnotherUniverse(Long universeId) {
        return universeService.defaultDbConnectionForUniverse(universeId)
                .map(source -> universeService.universeIdsForDbConnection(source.getId()).stream()
                        .anyMatch(bound -> !bound.equals(universeId)))
                .orElse(false);
    }

    private String nextSetupBranchName(Long universeId) {
        Set<String> taken = slVersionQueryService.listVersions(universeId).stream()
                .map(LayerVersion::getBranchName)
                .collect(Collectors.toCollection(() -> new TreeSet<>(String.CASE_INSENSITIVE_ORDER)));
        if (!taken.contains(SETUP_BRANCH_NAME)) {
            return SETUP_BRANCH_NAME;
        }
        for (int suffix = 2; suffix < 1000; suffix++) {
            String candidate = SETUP_BRANCH_NAME + "-" + suffix;
            if (!taken.contains(candidate)) {
                return candidate;
            }
        }
        throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                "설치 Branch 이름을 더 만들 수 없습니다.");
    }

    /**
     * 빠진 표준 context 를 채운다. 배포가 부팅 시드를 꺼 둔 상태에서 만들어진 범위를 되살리는
     * 자리다 — 이제 조립이 이것을 강제하므로 새로 만든 범위는 여기 올 일이 없고, 그 이전에 태어난
     * 범위만 온다.
     *
     * <p>main 에 표준 context 가 빠져 있을 때만 연다 — 복구는 main 에 새 커밋을 만들고 살아 있는 Branch 에 쓰는데
     * Editor 판정도 승인도 없다. 다 갖춘 범위에서 열려 있으면 배정만 있는 사람이 운영 중인 범위의 정의를 바꾼다.
     * PR 이 열린 Branch 는 쓰지 않는다.
     */
    @Transactional
    public ContextRepairDto repairContext(String userId) {
        Long universeId = settingService.assignedUniverseIdOf(userId);
        if (universeId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "DB Source 를 먼저 연결해주세요.");
        }
        List<String> skipped = VersionWriteGuard.asInstallation(
                () -> seedLoader.countMissingForUniverse(universeId) > 0,
                () -> seedLoader.repairUniverse(universeId));
        log.info("설치 흐름 context 복구: userId={}, universeId={}, PR 이 열려 건너뛴 Branch={}",
                userId, universeId, skipped);
        return new ContextRepairDto(stateOf(userId), skipped);
    }
}
