package com.daquv.quviagent.apps;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.storedvalue.StoredEnum;
import com.daquv.quviagent.storedvalue.StoredValues;

/**
 * 사람이 가진 앱의 Report Version — 저장할 때마다 그 앱의 정의(번들, manifest 포함)를 한 줄씩 남기는 선형 이력. 앱마다 따로다.
 * quvi-data 의 {@code ReportVersionService} 를 옮긴 것이고 규칙이 같다: 저장한 결과를 남기되 마지막 것과 같으면 남기지 않고, 앱마다
 * 배포가 정한 수만 두며 가장 오래된 것부터 밀려나고, 운영자가 주인 자리에서 저장한 것은 주인 것과 갈라 적는다(누구인지는 적지 않는다).
 *
 * <p>되살리기는 여기 없다 — 불러온 정의는 Canvas 의 초안이 되고, 저장해야 지금 것이 된다. 그 저장이 다시 새 Report Version 이다.
 *
 * <p>불변식: 줄이 가리키는 번들은 지워지지 않는다 — 번들은 해시로 불변이고 앱 저장소는 번들을 지우지 않는다. 번들을 치우는 일이 생기면
 * 이 표가 가리키는 해시도 살아 있는 참조로 세어야 한다.
 *
 * <p>권한을 검사하지 않는다 — 부르는 쪽이 고칠 수 있는 앱을 넘긴다.
 */
@Slf4j
@Service
class AppReportVersions {

    /**
     * 앱 하나가 들고 있는 Report Version 수의 기본값 — quvi-data 가 보고서마다 두는 수({@code quvi.report.versions-to-keep})의 기본값과
     * 같다. 배포가 그 값을 바꿨으면 같은 env 를 읽어 앱도 따른다(application.yml).
     */
    static final int DEFAULT_KEEP = 20;
    private static final int RETRIES = 3;

    @StoredEnum
    enum SavedBy {
        OWNER,
        /** 운영자가 주인 자리에서 저장했다. */
        OPERATOR,
        /** 이력이 모르는 길로 생긴 모습 — 이 기능 전에 저장된 것, 복사·가져오기로 난 첫 모습. 누가 만들었는지 모른다. */
        UNTRACKED,
        /** 더 새 버전이 적은, 이 버전이 모르는 값 — 누가 저장했는지 모르는 것으로 보인다. */
        UNREAD
    }

    /** @param savedAt UTC 벽시계 */
    record Kept(long number, String bundleHash, String name, SavedBy savedBy, LocalDateTime savedAt) {
    }

    /** 다른 곳(옮긴 보고서)에서 가져와 남기는 정의 — 번들은 이미 저장소에 있어야 한다. @param savedAt UTC 벽시계 */
    record Earlier(String bundleHash, String name, SavedBy savedBy, LocalDateTime savedAt) {
    }

    private final QuringAppReportVersionRepository rows;
    private final TransactionTemplate tx;
    private final int keep;

    AppReportVersions(QuringAppReportVersionRepository rows, PlatformTransactionManager transactionManager,
                      @Value("${quvi.apps.versions-to-keep:" + DEFAULT_KEEP + "}") int keep) {
        this.rows = rows;
        this.tx = new TransactionTemplate(transactionManager);
        this.keep = keep > 0 ? keep : DEFAULT_KEEP;
    }

    int keep() {
        return keep;
    }

    /** 최근 것이 앞이다. */
    List<Kept> of(String appId) {
        return tx.execute(status -> rows.findByAppIdOrderByVersionNoDesc(appId).stream()
                .map(AppReportVersions::kept).toList());
    }

    Optional<Kept> one(String appId, long number) {
        return tx.execute(status -> rows.findByAppIdAndVersionNo(appId, number).map(AppReportVersions::kept));
    }

    /**
     * 덮어쓰기 <b>직전</b> — 지금 정의가 마지막 Report Version 이 아니면 먼저 남긴다. 이 기능 전에 저장된 앱, 복사·가져오기로 난 앱도
     * 첫 저장 뒤에 그 전으로 돌아갈 수 있다. 실패하면 던진다 — 바뀌기 전 정의를 남기지 못한 저장은 하지 않는다.
     */
    // quvi-data 는 이력이 하나도 없을 때만 남긴다(보고서는 칩 삭제가 저장 없이 정의를 바꿔 그 중간 모습을 남기지 않으려고). 앱에는
    // 그런 길이 없고, 지난 저장의 기록이 실패했어도 바뀌기 전 정의가 남도록 "마지막 것과 다르면" 으로 묻는다.
    void beforeOverwrite(AppStore.View current) {
        append(current.id(), current.bundleHash(), current.name(), SavedBy.UNTRACKED, now());
    }

    /**
     * 쓰기 <b>뒤</b> — 방금 쓴 정의를 남긴다. 마지막 것과 같으면 남기지 않는다. 앱은 이미 저장됐으므로 실패는 던지지 않는다 — 다음 저장의
     * {@link #beforeOverwrite} 가 그 정의를 남긴다.
     */
    void afterWrite(String appId, String bundleHash, String name, boolean byOwner) {
        try {
            append(appId, bundleHash, name, byOwner ? SavedBy.OWNER : SavedBy.OPERATOR, now());
        } catch (RuntimeException e) {
            log.warn("app '{}' was saved, but its Report Version could not be recorded: {}", appId, e.toString());
        }
    }

    /** 오래된 것부터 남긴다 — 부르는 쪽이 넘긴 순서가 번호의 순서다. */
    void carry(String appId, List<Earlier> oldestFirst) {
        for (Earlier earlier : oldestFirst) {
            append(appId, earlier.bundleHash(), earlier.name(), earlier.savedBy(), earlier.savedAt());
        }
    }

    /** 앱을 지울 때 — 부르는 쪽의 트랜잭션 안에서. */
    void purge(String appId) {
        rows.deleteByApp(appId);
    }

    private void append(String appId, String bundleHash, String name, SavedBy savedBy, LocalDateTime at) {
        String shown = name == null || name.length() <= AppManifest.NAME_MAX ? name : name.substring(0, AppManifest.NAME_MAX);
        for (int attempt = 0; attempt < RETRIES; attempt++) {
            try {
                tx.executeWithoutResult(status -> {
                    Optional<QuringAppReportVersion> last = rows.findFirstByAppIdOrderByVersionNoDesc(appId);
                    if (last.isPresent() && last.get().getBundleHash().equals(bundleHash)) {
                        return;
                    }
                    long number = last.map(v -> v.getVersionNo() + 1).orElse(1L);
                    rows.saveAndFlush(QuringAppReportVersion.builder().appId(appId).versionNo(number)
                            .bundleHash(bundleHash).appName(shown).savedBy(savedBy.name()).savedAt(at).build());
                    rows.deleteOlderThan(appId, number - keep + 1);
                });
                return;
            } catch (DataIntegrityViolationException e) {
                // 같은 앱의 다른 저장이 그 번호를 먼저 썼다 — 다시 읽어 다음 번호로.
            }
        }
        throw new IllegalStateException("app '" + appId + "' kept being saved while its Report Version was recorded");
    }

    private static Kept kept(QuringAppReportVersion row) {
        return new Kept(row.getVersionNo(), row.getBundleHash(), row.getAppName(), savedBy(row),
                row.getSavedAt());
    }

    private static SavedBy savedBy(QuringAppReportVersion row) {
        SavedBy stored = StoredValues.read(SavedBy.class, row.getSavedBy());
        return stored == SavedBy.UNREAD ? SavedBy.UNTRACKED : stored;
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(Clock.systemUTC()).withNano(0);
    }
}
