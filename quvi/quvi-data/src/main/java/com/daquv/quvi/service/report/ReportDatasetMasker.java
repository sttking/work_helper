package com.daquv.quvi.service.report;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.dto.report.ReportDatasetPageDto;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Component;

/**
 * 보고서 스냅샷이 나가는 자리의 Masking. 스냅샷은 <b>늘 원본</b>이고,
 * 가리는 일은 나가는 자리마다 여기를 지나며 일어난다 — 판정은 SQL 을 실행한 자리가 스냅샷과 함께 남긴 것을 쓴다.
 *
 * <p>{@link DatasetInfo} 는 변형하지 않고 가린 사본을 돌려준다 — 호출자가 같은 목록을 저장에도 쓴다. 페이지
 * DTO 는 저장소가 호출마다 새로 만든 것이라 그 자리에서 갈아끼운다.
 */
@Component
@RequiredArgsConstructor
public class ReportDatasetMasker {

    private final UserRoleService userRoleService;

    /** 실행 결과의 판정을 dataset 에 옮긴다 — 저장소가 스냅샷과 함께 적는다. */
    public static void record(DatasetInfo ds, FederationQueryExecutor.ShapedExecution exec) {
        ds.setOperatorMask(exec.operatorMask());
        ds.setUserMask(exec.userMask());
    }

    /** 이 사람이 운영자(Universe Admin·System Admin)인가. 모르면 false — 더 가려진 쪽이 나간다. */
    public boolean isOperator(String userId) {
        return MaskingViewer.isOperator(userRoleService.rolesOfUserId(userId));
    }

    public ReportDatasetPageDto forViewer(ReportDatasetPageDto page, boolean operator) {
        if (page == null || page.getRows() == null) {
            return page;
        }
        Map<Integer, MaskFormat> plan = pick(page.getOperatorMask(), page.getUserMask(), operator);
        if (plan.isEmpty()) {
            return page;
        }
        SqlResult masked = SensitiveMasker.applyPlan(new SqlResult(page.getColumns(), page.getRows()), plan);
        page.setColumns(masked.columns());
        page.setRows(masked.rows());
        return page;
    }

    /** 이 열람자에게 가려져 나가는 컬럼이 하나라도 있는가 — 화면이 빈 값의 이유를 말할 근거다. */
    public boolean masksAnything(List<DatasetInfo> datasets, boolean operator) {
        return datasets != null && datasets.stream().anyMatch(ds -> ds != null
                && !pick(ds.getOperatorMask(), ds.getUserMask(), operator).isEmpty());
    }

    /** {@link #masksAnything} 의 행 없는 판 — 저장소가 알려 주는 가릴 판정만으로 같은 답을 낸다. */
    public boolean masksAnythingIn(List<ReportDataStorageService.DatasetSummary> summaries, boolean operator) {
        return summaries != null && summaries.stream().anyMatch(s -> s != null
                && !pick(s.operatorMask(), s.userMask(), operator).isEmpty());
    }

    public List<DatasetInfo> forViewer(List<DatasetInfo> datasets, boolean operator) {
        return masked(datasets, operator);
    }

    /**
     * agent 에게 줄 표본. "agent 는 원본을 본다" 의 예외다 — 보고서를 쓰는 agent 가 하는 일은 데이터에 묶이는
     * 템플릿을 쓰는 것이라 값의 원본이 필요 없고, 본 값은 문서에 리터럴로 굳어 그 문서를 여는 모든 사람에게
     * 간다. 누가 열지 모르므로 가장 센 쪽(일반 사용자용)으로 가린다.
     */
    public SqlResult forAgent(SqlResult rows, FederationQueryExecutor.ShapedExecution exec) {
        return SensitiveMasker.applyPlan(rows, pick(exec.operatorMask(), exec.userMask(), false));
    }

    private static List<DatasetInfo> masked(List<DatasetInfo> datasets, boolean operator) {
        if (datasets == null) {
            return null;
        }
        List<DatasetInfo> out = new ArrayList<>(datasets.size());
        for (DatasetInfo ds : datasets) {
            Map<Integer, MaskFormat> plan = ds == null
                    ? Map.of() : pick(ds.getOperatorMask(), ds.getUserMask(), operator);
            if (plan.isEmpty() || ds.getRawData() == null) {
                out.add(ds);
                continue;
            }
            DatasetInfo copy = new DatasetInfo();
            BeanUtils.copyProperties(ds, copy);
            // copyProperties 는 setter 없는 행 두 칸을 옮기지 않는다 — 가린 앞부분과 원본의 저장소 좌표를 함께 넣는다.
            copy.setRows(SensitiveMasker.applyPlan(ds.getRawData(), plan), ds.getStoredRows());
            out.add(copy);
        }
        return out;
    }

    /** 일반 사용자용이 운영자용을 포함한다 — 없으면 운영자용으로 내려간다. */
    private static Map<Integer, MaskFormat> pick(Map<Integer, MaskFormat> operators,
            Map<Integer, MaskFormat> users, boolean operator) {
        Map<Integer, MaskFormat> chosen = operator || users == null || users.isEmpty() ? operators : users;
        return chosen == null ? Map.of() : chosen;
    }
}
