package com.daquv.quvi.service.inquirypurpose;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeChoiceDto;
import com.daquv.quvi.entity.InquiryPurposeChoice;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.InquiryPurposeChoiceRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 내보내기는 기간의 고른 기록을 5000건까지 빠짐없이 담고, 그보다 많으면 일부만 담지 않고 거절한다.
 *          기록 화면의 한 쪽 크기는 내보내기를 자르지 않는다.
 *
 * Rule: IP-C2
 */
class InquiryPurposeExportTest extends BaseIntegrationTest {

    private static final long UNIVERSE = 987_660_101L;

    @Autowired private InquiryPurposeService service;
    @Autowired private InquiryPurposeChoiceRepository choiceRepository;

    @Test
    void everyChoiceOfThePeriodIsExportedPastTheRecordScreensPage() {
        // 화면 한 쪽(200)과 IN 목록 한 청크(500)를 모두 넘는다.
        int total = 501;
        choose(total);

        List<InquiryPurposeChoiceDto> exported = service.exportChoices(UNIVERSE, null, null, null, null);

        assertThat(exported).hasSize(total);
        assertThat(exported.get(0).chosenAt()).isAfter(exported.get(total - 1).chosenAt());
        assertThat(service.search(UNIVERSE, null, null, null, null, 0, total).getContent()).hasSize(200);
    }

    @Test
    void morePastTheLimitIsRefusedNotCut() {
        choose(InquiryPurposeService.EXPORT_MAX_CHOICES + 1);

        assertThatThrownBy(() -> service.exportChoices(UNIVERSE, LocalDate.now().minusDays(1), LocalDate.now(),
                null, null)).isInstanceOf(BusinessException.class).hasMessageContaining("기간을 좁혀");
    }

    private void choose(int count) {
        LocalDateTime now = LocalDateTime.now();
        List<InquiryPurposeChoice> rows = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            rows.add(InquiryPurposeChoice.builder().universeId(UNIVERSE).userId("user" + (i % 7))
                    .purposeCode("ANALYSIS").purposeName("업무 분석").chosenAt(now.minusSeconds(i)).build());
        }
        choiceRepository.saveAll(rows);
    }
}
