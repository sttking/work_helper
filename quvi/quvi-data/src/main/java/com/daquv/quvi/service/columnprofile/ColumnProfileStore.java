package com.daquv.quvi.service.columnprofile;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.ColumnProfile;
import com.daquv.quvi.entity.ColumnProfileValue;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ColumnProfileRepository;
import com.daquv.quvi.repository.ColumnProfileValueRepository;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Location;
import com.daquv.quvi.service.sql.ResultPresentation;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.util.GetOrCreate;
import com.daquv.quvi.util.Utf8Text;

import lombok.RequiredArgsConstructor;

/**
 * Column Profile 의 쓰기 — 수집 결과를 담고 실패를 남긴다. 고객 DB 를 읽는 동안 트랜잭션을 들고 있지 않도록 수집과 갈라 두었다.
 *
 * <p>실패는 상태·사유·시각만 바꾼다: 앞선 수집의 수치와 값은 그대로 남는다.
 *
 * <p>계약: Universe 가 해체 중이거나 없으면 만들지도 담지도 않고 던진다.
 */
@Component
@RequiredArgsConstructor
public class ColumnProfileStore {

    /** 한 profile 이 담는 값의 최대 개수. */
    public static final int VALUE_CAP = 20_000;

    public static final String SUCCESS = "SUCCESS";
    public static final String FAILED = "FAILED";

    // quvi_column_profile_value.item_value 는 VARCHAR(500) 이다 — Oracle 의 기본 길이 단위가 바이트라 문자가 아니라 UTF-8 바이트로 잰다.
    private static final int VALUE_BYTES = 500;
    private static final int MESSAGE_BYTES = 4000;

    private final ColumnProfileRepository profileRepository;
    private final ColumnProfileValueRepository valueRepository;
    private final UniverseService universeService;
    private final TransactionTemplate transaction;

    /**
     * 한 수집이 읽은 것.
     *
     * @param groups 값과 행 수의 쌍({@code [value, count]}), 행 수 내림차순
     * @param capped 읽는 쪽이 상한에서 끊어 {@code groups} 뒤에 값이 더 있다
     */
    public record Measured(Long rowCount, Long nullCount, List<Object[]> groups, boolean capped) {}

    /**
     * (Universe, 위치, Operator) 의 profile — 없으면 아직 수집하지 않은 채로 만든다. 같은 profile 을 둘이 동시에 처음 만들면 진
     * 쪽은 unique 위반을 삼키고 이긴 쪽의 행을 다시 읽는다.
     *
     * <p>계약: 호출 트랜잭션 밖에서 부른다. 안에서 경합에 지면 그 트랜잭션이 rollback-only 가 되어, 다시 읽어 돌려줘도 호출자의
     * 커밋이 깨진다 — 그래서 이 메서드는 조회와 저장을 한 트랜잭션으로 묶지 않고 각자 커밋한다.
     */
    public ColumnProfile ensure(Long universeId, Location location, String operatorUserId) {
        String key = ColumnProfileTargets.profileKey(location, operatorUserId);
        return GetOrCreate.getOrCreate(
                () -> profileRepository.findByUniverseIdAndProfileKey(universeId, key),
                () -> transaction.execute(status -> {
                    universeService.requireNotDissolving(universeId);
                    return profileRepository.saveAndFlush(ColumnProfile.builder()
                            .universeId(universeId)
                            .universeSourceId(location.universeSourceId())
                            .dbName(location.dbName())
                            .schemaName(location.schemaName())
                            .tableName(location.tableName())
                            .columnName(location.columnName())
                            .operatorUserId(operatorUserId)
                            .profileKey(key)
                            .build());
                }));
    }

    /** profile 과 그 값을 지운다. 이미 없으면 아무것도 하지 않는다. */
    @Transactional
    public void drop(Long profileId) {
        // DB FK 에 기대지 않는다 — 값을 먼저 지운다.
        valueRepository.deleteByProfileId(profileId);
        profileRepository.deleteById(profileId);
    }

    /** 수치를 바꾸고 값을 통째로 갈아 끼운다. 상한을 넘었거나 담지 못한 값이 있으면 불완전으로 남긴다. */
    @Transactional
    public ColumnProfile recordSuccess(Long profileId, Measured measured) {
        ColumnProfile profile = require(profileId);
        boolean complete = !measured.capped();
        long distinct = 0;
        List<ColumnProfileValue> kept = new ArrayList<>();
        for (Object[] group : measured.groups()) {
            Object value = group.length > 0 ? group[0] : null;
            // NULL 은 값이 아니다 — 수는 nullCount 가 진다.
            if (value == null) continue;
            distinct++;
            if (kept.size() >= VALUE_CAP) {
                complete = false;
                continue;
            }
            String text = asText(value);
            if (text == null || Utf8Text.exceedsBytes(text, VALUE_BYTES)) {
                // 잘라 담으면 DB 에 없는 값이 목록에 들어간다 — 빼고, 목록이 전부가 아니라고 남긴다.
                complete = false;
                continue;
            }
            kept.add(ColumnProfileValue.builder()
                    .profileId(profileId)
                    .itemValue(text)
                    .frequency(group.length > 1 ? toLong(group[1]) : null)
                    .build());
        }
        valueRepository.deleteByProfileId(profileId);
        valueRepository.saveAll(kept);
        profile.setRowCount(measured.rowCount());
        profile.setNullCount(measured.nullCount());
        profile.setDistinctCount(distinct);
        profile.setValuesComplete(complete);
        profile.setLastCollectedAt(LocalDateTime.now());
        profile.setLastCollectionStatus(SUCCESS);
        profile.setLastCollectionMessage(String.format("수집 완료: 값 %d개%s", kept.size(), complete ? "" : " (일부)"));
        return saveUnlessDissolving(profile);
    }

    @Transactional
    public ColumnProfile recordFailure(Long profileId, String message) {
        ColumnProfile profile = require(profileId);
        profile.setLastCollectedAt(LocalDateTime.now());
        profile.setLastCollectionStatus(FAILED);
        profile.setLastCollectionMessage(message == null ? null : Utf8Text.truncateToBytes(message, MESSAGE_BYTES));
        return saveUnlessDissolving(profile);
    }

    private ColumnProfile saveUnlessDissolving(ColumnProfile profile) {
        ColumnProfile saved = profileRepository.saveAndFlush(profile);
        universeService.requireNotDissolving(profile.getUniverseId());
        return saved;
    }

    private ColumnProfile require(Long profileId) {
        return profileRepository.findById(profileId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Column Profile 을 찾을 수 없습니다: " + profileId));
    }

    // 문자열로 되읽을 수 없는 값(바이너리)은 null — 목록에 넣으면 DB 에 없는 철자가 값이 된다.
    // 값은 agent 가 결과에서 읽는 글자로 담는다 — Decoding Rule 이 이 목록으로 agent 의 리터럴을 붙잡는데, Oracle NUMBER 의 1E+1·
    // Timestamp 의 00:00:00.0 으로 담으면 agent 가 결과에서 본 10·2024-03-01 이 목록 밖이 된다.
    private static String asText(Object value) {
        if (value instanceof byte[]) return null;
        return ResultPresentation.cellText(value);
    }

    private static Long toLong(Object count) {
        if (count instanceof Number n) return n.longValue();
        return count == null ? null : Long.valueOf(count.toString());
    }
}
