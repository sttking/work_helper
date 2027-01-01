package com.daquv.quvi.service.universe;

import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.introspection.InformationSchemaService;

import com.daquv.quvi.dto.dbbrowse.DbBrowseSourceDto;
import com.daquv.quvi.dto.universe.UniverseSourceDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.util.DbSourceDisplay;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Universe 가 묶은 DB 소스를 화면 모양으로 내준다 — 라벨 조합이 여기 한 곳에 있어야 콘솔과 admin 이
 * 같은 소스를 같은 문자열로 부른다.
 *
 * <p>내주는 모양은 독자에 따라 둘이다: 배선을 다루는 운영자는 {@link #dbSourcesOf}(좌표·연결 id 포함),
 * 고객 화면은 {@link #customerDbSourcesOf}(이름만). 둘을 한 모양으로 합치지 말 것 — 운영자 쪽에 필드를
 * 더하면 그것이 고객 브라우저까지 간다.
 *
 * <p>기본 schema·catalog 는 연결 속성만으로 해석되는 값이라 여기서 함께 싣는다 — <b>접속을 열지 않는다.</b>
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UniverseSourceViewService {

    private final UniverseService universeService;
    private final DbSourceRepository dbConnectionRepository;
    private final InformationSchemaService informationSchemaService;
    private final DbSourceService dbConnectionService;

    /** 묶인 순서대로. 지워진 DbSource 를 가리키는 binding 은 빠진다 — 지목할 수 없는 소스다. */
    public List<UniverseSourceDto> dbSourcesOf(Long universeId) {
        Bound bound = boundSourcesOf(universeId);

        // 라벨은 카탈로그가 정한다 — 이 Universe 가 든 소스만 놓고 다시 가르면 같은 연결이 콘솔과
        // 여기서 다르게 불린다(중복 해소가 목록 범위에 좌우되기 때문).
        Map<Long, String> labels = dbConnectionService.labelsByConnectionId();

        List<UniverseSourceDto> sources = new ArrayList<>(bound.connections().size());
        for (int i = 0; i < bound.connections().size(); i++) {
            DbSource conn = bound.connections().get(i);
            sources.add(UniverseSourceDto.builder()
                    .universeSourceId(bound.bindingIds().get(i))
                    .dbConnectionId(conn.getId())
                    .label(labels.get(conn.getId()))
                    .dbType(conn.getDbType() == null ? null : conn.getDbType().name())
                    .connectionType(conn.getConnectionType() == null ? null : conn.getConnectionType().name())
                    .defaultSchema(informationSchemaService.resolveSchema(null, conn))
                    .defaultSchemaWithheld(informationSchemaService.defaultSchemaWithheldReason(conn))
                    .defaultCatalog(conn.resolveCatalogQualifier())
                    .readCatalog(conn.readCatalog())
                    .active(conn.isActive())
                    .build());
        }
        return sources;
    }

    /**
     * 같은 목록의 고객용 모양 — binding·이름·활성 여부만. 접속 좌표도, 카탈로그 전역 연결 id 도 없다.
     *
     * <p>이름의 중복 해소는 <b>이 Universe 안에서만</b> 한다(운영자 라벨은 전 카탈로그를 놓고 한다).
     * 고객이 보는 목록이 이것 하나뿐이라 그 밖의 소스 때문에 붙은 구분자는 설명할 대상이 없다.
     */
    public List<DbBrowseSourceDto> customerDbSourcesOf(Long universeId) {
        Bound bound = boundSourcesOf(universeId);
        List<String> names = DbSourceDisplay.customerLabels(bound.connections().stream()
                .map(DbSourceService::coordinateOf).toList());

        List<DbBrowseSourceDto> sources = new ArrayList<>(bound.connections().size());
        for (int i = 0; i < bound.connections().size(); i++) {
            sources.add(new DbBrowseSourceDto(bound.bindingIds().get(i), names.get(i),
                    bound.connections().get(i).isActive()));
        }
        return sources;
    }

    /** 같은 순서·같은 길이의 두 목록. */
    private record Bound(List<DbSource> connections, List<Long> bindingIds) {
    }

    private Bound boundSourcesOf(Long universeId) {
        List<DbSource> connections = new ArrayList<>();
        List<Long> bindingIds = new ArrayList<>();
        for (Long sourceId : universeService.dbSourceIdsOf(universeId)) {
            dbConnectionRepository.findById(sourceId).ifPresent(conn -> {
                connections.add(conn);
                bindingIds.add(universeService.universeSourceIdFor(universeId, sourceId));
            });
        }
        return new Bound(connections, bindingIds);
    }
}
