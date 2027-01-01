package com.daquv.quvi.service.columnprofile;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.columnprofile.ColumnProfileSummaryDto;
import com.daquv.quvi.dto.columnprofile.ColumnProfileValueDto;
import com.daquv.quvi.dto.columnprofile.ColumnProfileValuePageDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.ColumnProfile;
import com.daquv.quvi.entity.ColumnProfileValue;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DecodingRule;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ColumnProfileRepository;
import com.daquv.quvi.repository.ColumnProfileValueRepository;
import com.daquv.quvi.repository.DecodingRuleRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Location;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Target;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.analyze.SqlAnalyzer;
import com.daquv.quvi.service.sql.mask.AdminScreenGroup;
import com.daquv.quvi.service.sql.mask.MaskingView;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.util.PageBounds;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Column Profile 을 운영자 화면에 낸다. 값은 원본으로 담겨 있어 보는 사람의 Masking 판정으로 가려 낸다 — 판정을 내릴 수 없으면
 * 통째로 가린다. Access Rule 로 좁히지는 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ColumnProfileQueryService {

    static final int MAX_PAGE_SIZE = 500;

    private final ColumnProfileTargets targets;
    private final MappedSemanticColumns mappedColumns;
    private final ColumnProfileRepository profileRepository;
    private final ColumnProfileValueRepository valueRepository;
    private final DecodingRuleRepository ruleRepository;
    private final LayerVersionRepository versionRepository;
    private final AccessShapingService accessShapingService;
    private final UniverseService universeService;
    private final InformationSchemaService informationSchemaService;

    /** 그 version 에서 profile 을 요구하는 규칙마다 한 줄. */
    @Transactional(readOnly = true)
    public List<ColumnProfileSummaryDto> summaries(Long versionId) {
        return summarize(targets.forVersion(versionId), versionId);
    }

    /** 규칙 하나의 줄 — 그 규칙이 profile 을 요구하지 않으면 profile 칸이 빈 줄이다. */
    @Transactional(readOnly = true)
    public ColumnProfileSummaryDto summary(Long ruleId) {
        Target target = targets.forRule(ruleId);
        return summarize(List.of(target), target.rule().getVersionId()).get(0);
    }

    private List<ColumnProfileSummaryDto> summarize(List<Target> ts, Long versionId) {
        if (ts.isEmpty()) return List.of();
        Map<Location, String> semanticNames = mappedColumns.semanticNames(versionId);
        Long universeId = ts.get(0).rule().getUniverseId();
        List<String> keys = ts.stream().map(Target::profileKey).filter(Objects::nonNull).distinct().toList();
        Map<String, ColumnProfile> byKey = keys.isEmpty() ? Map.of()
                : profileRepository.findByUniverseIdAndProfileKeyIn(universeId, keys).stream()
                        .collect(Collectors.toMap(ColumnProfile::getProfileKey, Function.identity(), (a, b) -> a));
        List<ColumnProfileSummaryDto> out = new ArrayList<>(ts.size());
        for (Target t : ts) {
            String key = t.profileKey();
            ColumnProfile p = key == null ? null : byKey.get(key);
            String semanticName = t.location() == null ? null : semanticNames.get(t.location());
            ColumnProfileSummaryDto.ColumnProfileSummaryDtoBuilder row = ColumnProfileSummaryDto.builder()
                    .ruleId(t.rule().getId())
                    .target(t.location() == null ? DecodingRule.ANY_TARGET : t.location().display())
                    .semanticName(semanticName)
                    .resolved(semanticName != null);
            if (p != null) measured(row, p);
            out.add(row.build());
        }
        return out;
    }

    /**
     * 아직 저장하지 않은 규칙이 지목할 column 의 줄 — {@code ruleId} 가 비고, 모은 적이 없으면 profile 칸이 빈다. 계약: {@code location}
     * 이 {@code versionId} 의 활성 semantic column 이 싣는 것이 아니면 던진다.
     */
    @Transactional(readOnly = true)
    public ColumnProfileSummaryDto draftSummary(Long versionId, Location location, String operator) {
        String semanticName = mappedColumns.semanticNames(versionId).get(location);
        if (semanticName == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 Version 의 Semantic Layer 에 없는 column 입니다: " + location.display());
        }
        ColumnProfileSummaryDto.ColumnProfileSummaryDtoBuilder row = ColumnProfileSummaryDto.builder()
                .target(location.display())
                .semanticName(semanticName)
                .resolved(true);
        if (operator != null && !operator.isBlank()) {
            Long universeId = versionRepository.findById(versionId).map(LayerVersion::getUniverseId)
                    .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Version 을 찾을 수 없습니다: " + versionId));
            profileRepository.findByUniverseIdAndProfileKeyIn(universeId,
                            List.of(ColumnProfileTargets.profileKey(location, operator)))
                    .stream().findFirst().ifPresent(p -> measured(row, p));
        }
        return row.build();
    }

    private void measured(ColumnProfileSummaryDto.ColumnProfileSummaryDtoBuilder row, ColumnProfile p) {
        row.profileId(p.getId())
                .rowCount(p.getRowCount())
                .nullCount(p.getNullCount())
                .distinctCount(p.getDistinctCount())
                .valuesComplete(p.getValuesComplete())
                .valueCount(valueRepository.countByProfileId(p.getId()))
                .lastCollectedAt(p.getLastCollectedAt())
                .lastCollectionStatus(p.getLastCollectionStatus())
                .lastCollectionMessage(p.getLastCollectionMessage());
    }

    /** 계약: {@code page} 는 0 부터, {@code size} 는 1..{@value #MAX_PAGE_SIZE} 로 접는다. */
    @Transactional(readOnly = true)
    public ColumnProfileValuePageDto values(Long profileId, String query, int page, int size, String viewerId) {
        ColumnProfile profile = requireProfile(profileId);
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        PageRequest pageable = PageBounds.of(p, s,
                Sort.by(Sort.Order.desc("frequency"), Sort.Order.asc("itemValue"), Sort.Order.asc("id")));
        Page<ColumnProfileValue> found = query == null || query.isBlank()
                ? valueRepository.findByProfileId(profileId, pageable)
                : valueRepository.findByProfileIdAndItemValueContainingIgnoreCase(profileId, query.strip(), pageable);
        List<ColumnProfileValueDto> items = found.getContent().stream()
                .map(v -> ColumnProfileValueDto.builder().itemValue(v.getItemValue()).frequency(v.getFrequency()).build())
                .toList();
        return ColumnProfileValuePageDto.builder()
                .items(maskedForViewer(profile, items, viewerId))
                .total(found.getTotalElements())
                .page(p)
                .size(s)
                .build();
    }

    @Transactional(readOnly = true)
    public Long universeIdOfProfile(Long profileId) {
        return requireProfile(profileId).getUniverseId();
    }

    @Transactional(readOnly = true)
    public String operatorOfRule(Long ruleId) {
        return targets.forRule(ruleId).operatorUserId();
    }

    @Transactional(readOnly = true)
    public Long versionIdOfRule(Long ruleId) {
        return ruleRepository.findById(ruleId).map(DecodingRule::getVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Decoding Rule 을 찾을 수 없습니다: " + ruleId));
    }

    // Code Mapping 의 수집 값과 같은 자리(Console 묶음)·같은 판정이다. 판정은 그 값을 낸 profiling statement 의 라인리지로
    // 내린다 — 결과 열은 물리 column 이름이라 Masking 사전의 이름에 그대로 걸린다. agent tool 도 이 길로 읽고 그 결과는 대화에
    // 남는다 — 그래서 묶음의 영속 여부까지 보는 판정이다.
    private List<ColumnProfileValueDto> maskedForViewer(ColumnProfile profile, List<ColumnProfileValueDto> items,
            String viewerId) {
        if (items.isEmpty()) return items;
        MaskingView view = MaskingViewer.viewForCurrentScope(AdminScreenGroup.CONSOLE, viewerId,
                AuthContext.getCurrentRoles());
        if (view == MaskingView.ORIGINAL) return items;
        List<Object[]> rows = items.stream().map(v -> new Object[]{v.getItemValue()}).toList();
        SqlResult stored = new SqlResult(List.of(new ColumnHeader(profile.getColumnName(), ColumnType.VARCHAR)), rows);
        SqlResult shown;
        try {
            DbSource connection = universeService.dbConnectionForBinding(profile.getUniverseSourceId())
                    .orElseThrow(() -> new IllegalStateException("Column Profile 의 DB Source 연결이 없다"));
            String sql = ProfilingStatement.of(connection, locationOf(profile),
                    informationSchemaService.resolveSchema(null, connection)).valuesSql();
            SensitiveMasker.Catalog catalog = accessShapingService.shaperForConnection(connection, viewerId)
                    .map(shaper -> view.operatorVerdict() ? shaper.operatorCatalog() : shaper.userCatalog())
                    .orElse(null);
            shown = catalog == null || catalog.isEmpty() ? stored
                    : SensitiveMasker.mask(catalog, sql, maskingTrace(sql, connection), stored).result();
        } catch (RuntimeException e) {
            // 가려야 할 column 을 모르는 채로 원본을 내보내지 않는다.
            log.warn("Column Profile 값 Masking 판정 실패 — 값을 통째로 가린다 - profileId={}: {}",
                    profile.getId(), e.getMessage());
            shown = SensitiveMasker.applyPlan(stored, Map.of(0, MaskFormat.FULL));
        }
        List<ColumnProfileValueDto> out = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            Object cell = shown.rows().get(i)[0];
            out.add(ColumnProfileValueDto.builder()
                    .itemValue(cell == null ? null : cell.toString())
                    .frequency(items.get(i).getFrequency())
                    .build());
        }
        return out;
    }

    // 읽지 못하면 null — 그러면 결과 열 이름으로만 맞춘다.
    private static Map<String, String> maskingTrace(String sql, DbSource connection) {
        try {
            SqlAnalyzer.Analysis analysis = SqlAnalyzer.analyze(sql, connection.resolveDialect(), null, false);
            return analysis == null || !analysis.valid() ? null : analysis.maskingAliasTrace();
        } catch (RuntimeException e) {
            log.debug("Column Profile Masking 되짚기 실패 — 결과 열 이름으로만 맞춘다: {}", e.getMessage());
            return null;
        }
    }

    private static Location locationOf(ColumnProfile profile) {
        return new Location(profile.getUniverseSourceId(), profile.getDbName(), profile.getSchemaName(),
                profile.getTableName(), profile.getColumnName());
    }

    private ColumnProfile requireProfile(Long profileId) {
        return profileRepository.findById(profileId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Column Profile 을 찾을 수 없습니다: " + profileId));
    }
}
