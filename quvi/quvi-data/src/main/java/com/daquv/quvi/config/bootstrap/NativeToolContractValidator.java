package com.daquv.quvi.config.bootstrap;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.repository.UniverseRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.TreeSet;

/**
 * 기동 맞추기 뒤 내장(native) 도구 name-contract 의 데이터 다리 정합성을 검증한다
 *
 * <p>{@link ToolName} enum(코드 두 다리를 컴파일타임에 잠근 이름 계약) 을 기준으로 두 방향 대조:</p>
 * <ul>
 *   <li><b>A. contract ⊆ ACTIVE {@code quvi_tool}</b> — enum 의 모든 canonical 이름에 대응하는
 *       ACTIVE 행이 있는지. 없으면(행 부재 = rename 후 stale-seed 표면 Z / 행 DEACTIVE = 네이티브
 *       도구 soft-delete) 예외. DEACTIVE 도 노출 조회에서 빠져 silent gap 이므로 잡는다.</li>
 *   <li><b>B. seed manifest ⊆ contract</b> — {@code seed/tools.yaml} 의 모든 이름이 enum 에 있는지.
 *       없으면 새 네이티브 도구를 seed 엔 넣고 enum 등록을 빠뜨린 것.</li>
 * </ul>
 *
 * <p>데이터는 건드리지 않고 예외로만 알린다. {@link #verifySeedMatchesContract()} 는 기동 맞추기 전에 불러 기동을
 * 멈춘다. {@link #verify()} 는 공급이 행을 맞춘 뒤를 봐야 하므로 {@link SeedLoader} 가 맞추기를 끝낸 뒤 부른다 —
 * 그때는 요청 수신이 이미 열려 있어 기동을 멈추지 못하고, SeedLoader 가 ERROR 로 남긴다.
 * 반대 방향("ACTIVE 인데 핸들러도 seed 정의도 없는 행")은 여기 없다 — {@link SeedLoader} 가 그 행을 내린다.</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NativeToolContractValidator {

    private final ToolMainRepository toolMainRepository;
    private final UniverseRepository universeRepository;

    /**
     * 기동 맞추기 전에 도는 정의 다리 — DB 를 보지 않는다. 맞추기가 seed manifest 의 모든 정의를 행으로 넣으므로
     * name-contract 와 manifest 가 같은 집합이면 맞춘 뒤 모든 내장 이름에 ACTIVE 행이 선다. 어긋나면 던진다.
     */
    public static void verifySeedMatchesContract() {
        Set<String> notInContract = seededNamesOutsideContract();
        Set<String> notSeeded = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        notSeeded.addAll(ToolName.canonicalNames());
        notSeeded.removeAll(SeedManifest.readSeededToolNames());
        if (notInContract.isEmpty() && notSeeded.isEmpty()) return;
        StringBuilder msg = new StringBuilder("Native tool name-contract mismatch:\n");
        if (!notInContract.isEmpty()) {
            msg.append("  [B] seed/tools.yaml 에 있으나 ToolName enum 에 없음 (enum 등록 누락): ")
                    .append(notInContract).append('\n');
        }
        if (!notSeeded.isEmpty()) {
            msg.append("  [A] ToolName enum 에 있으나 seed/tools.yaml 에 없음 (seed 정의 누락): ")
                    .append(notSeeded).append('\n');
        }
        msg.append("  → ToolName enum · seed/tools.yaml 을 일치시키세요.");
        throw new IllegalStateException(msg.toString());
    }

    private static Set<String> seededNamesOutsideContract() {
        Set<String> contract = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        contract.addAll(ToolName.canonicalNames());
        Set<String> notInContract = new TreeSet<>();
        for (String seededName : SeedManifest.readSeededToolNames()) {
            if (!contract.contains(seededName)) {
                notInContract.add(seededName);
            }
        }
        return notInContract;
    }

    public void verify() {
        // 도구 행은 Universe 의 version 에 산다 — Universe 가 하나도 없는 배포는 아직 심을
        // 자리가 없었던 것이지 계약이 어긋난 것이 아니다. 여기서 던지면 조립 전 배포가 못 뜬다.
        if (universeRepository.count() == 0) {
            log.info("[NativeToolContract] Universe 가 없다 — 도구 계약 검사 보류");
            return;
        }
        // ── 검사 A: contract(enum canonical) ⊆ ACTIVE quvi_tool ──
        Set<String> activeToolNames = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        activeToolNames.addAll(toolMainRepository.findToolNamesAcrossVersionsByStatus(PromptStatus.ACTIVE));
        // 도구 행이 한 건도 없는 배포는 아직 아무도 채우지 않은 것이지 계약이 어긋난 것이 아니다. 한 건이라도
        // 있으면 채워진 것이므로 그때부터 계약이 성립해야 한다.
        if (activeToolNames.isEmpty()) {
            log.info("[NativeToolContract] ACTIVE 도구 행이 없다 — 도구 계약 검사 보류");
            return;
        }
        Set<String> missingActive = new TreeSet<>();
        for (ToolName tool : ToolName.values()) {
            if (!activeToolNames.contains(tool.wire())) {
                missingActive.add(tool.wire());
            }
        }

        Set<String> notInContract = seededNamesOutsideContract();

        if (!missingActive.isEmpty() || !notInContract.isEmpty()) {
            StringBuilder msg = new StringBuilder(
                    "Native tool name-contract mismatch:\n");
            if (!missingActive.isEmpty()) {
                msg.append("  [A] name-contract 이름인데 ACTIVE quvi_tool 행이 없음")
                        .append(" (rename 후 stale-seed 또는 네이티브 도구 soft-delete 의심): ")
                        .append(missingActive).append('\n');
            }
            if (!notInContract.isEmpty()) {
                msg.append("  [B] seed/tools.yaml 에 있으나 ToolName enum 에 없음 (enum 등록 누락): ")
                        .append(notInContract).append('\n');
            }
            msg.append("  → ToolName enum · seed/tools.yaml · 배포 DB 의 도구 정의를 일치시키세요.");
            throw new IllegalStateException(msg.toString());
        }

        log.info("NativeToolContractValidator: {} native tools verified against ACTIVE quvi_tool + seed manifest",
                ToolName.values().length);
    }
}
