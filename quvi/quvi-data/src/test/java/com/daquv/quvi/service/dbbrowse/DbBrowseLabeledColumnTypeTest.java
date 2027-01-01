package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.dto.dbbrowse.TablePreviewDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — DB 브라우저 결과에서 역매핑이 이름으로 덮은 컬럼은 헤더 타입도 {@code VARCHAR} 로 바뀐다. 이름이 찬
 * 컬럼이 숫자로 선언되면 화면이 숫자처럼(오른쪽 정렬·자릿수 구분) 그린다. 덮이지 않은 컬럼은 그대로다.
 */
class DbBrowseLabeledColumnTypeTest {

    @Test
    void onlyTheLabeledColumnIsRetypedToText() throws Exception {
        DbBrowseService.PreviewCollector collected = new DbBrowseService.PreviewCollector();
        collected.onHeader(List.of(new ColumnHeader("branch_cd", ColumnType.INTEGER),
                new ColumnHeader("amount", ColumnType.INTEGER)));
        collected.onBatch(List.<Object[]>of(new Object[]{"서울지점", 10}));

        collected.retype(Set.of(0));

        List<TablePreviewDto.PreviewColumn> columns = collected.columns();
        assertThat(columns.get(0).dataType()).isEqualTo("VARCHAR");
        assertThat(columns.get(0).numeric()).isFalse();
        assertThat(columns.get(1).dataType()).isEqualTo("INTEGER");
        assertThat(columns.get(1).numeric()).isTrue();
    }
}
