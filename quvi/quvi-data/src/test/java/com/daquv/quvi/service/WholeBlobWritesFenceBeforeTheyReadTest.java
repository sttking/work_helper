package com.daquv.quvi.service;

import com.daquv.quvi.service.sql.access.AttributeMappingService;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import com.daquv.quvi.dto.attribute.AttributeMappingDto;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.announcement.AnnouncementService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — 속성 이름 매핑과 배포 공지는 한 칸을 통째로 다시 쓰므로, 쓰는 길은 저장된 칸을 읽기 전에 울타리부터 잡는다.
 *
 * <p>잠그는 주장: 울타리 앞에서 읽으면 두 instance 가 같은 옛 본문을 읽고 나중에 쓴 쪽이 앞의 쓰기를 조용히 지운다.
 */
class WholeBlobWritesFenceBeforeTheyReadTest {

    private final TextStoreService textStore = mock(TextStoreService.class);
    private final UniverseConfigRepository configs = mock(UniverseConfigRepository.class);
    private final NamedLock namedLock = mock(NamedLock.class);
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void 속성_이름_매핑_저장은_읽기_전에_울타리를_잡는다() {
        AttributeMappingService service = new AttributeMappingService(configs, objectMapper,
                mock(CheckpointVersionService.class), namedLock);

        service.save(new AttributeMappingDto(List.of(new AttributeMappingDto.Entry("dept_cd", "deptCd", false))));

        InOrder order = inOrder(namedLock, configs);
        order.verify(namedLock).fence(SchedulerLock.LOCK_ATTRIBUTE_MAPPING);
        order.verify(configs).findById(UniverseConfig.DEPLOYMENT_ROW_ID);
    }

    @Test
    void 속성_이름_매핑_항목_저장은_읽기_전에_울타리를_잡는다() {
        AttributeMappingService service = new AttributeMappingService(configs, objectMapper,
                mock(CheckpointVersionService.class), namedLock);

        service.putEntry(new AttributeMappingDto.Entry("dept_cd", "deptCd", false));

        InOrder order = inOrder(namedLock, configs);
        order.verify(namedLock).fence(SchedulerLock.LOCK_ATTRIBUTE_MAPPING);
        order.verify(configs).findById(UniverseConfig.DEPLOYMENT_ROW_ID);
    }

    @Test
    void 공지_쓰기는_읽기_전에_울타리를_잡는다() {
        when(textStore.read(any(), anyString(), anyString())).thenReturn(null);
        AnnouncementService service = new AnnouncementService(textStore, objectMapper, namedLock);

        service.create(null, "info", "notice", null, null, "alice");

        InOrder order = inOrder(namedLock, textStore);
        order.verify(namedLock).fence(SchedulerLock.LOCK_ANNOUNCEMENT);
        order.verify(textStore).read(TextStoreEntityType.ANNOUNCEMENT, "GLOBAL", "items");
    }

    @Test
    void 공지_그룹_쓰기는_읽기_전에_울타리를_잡는다() {
        AnnouncementService service = new AnnouncementService(textStore, objectMapper, namedLock);

        service.createGroup("Update", null, true, "alice");

        InOrder order = inOrder(namedLock, textStore);
        order.verify(namedLock).fence(SchedulerLock.LOCK_ANNOUNCEMENT);
        order.verify(textStore).read(TextStoreEntityType.ANNOUNCEMENT, "GLOBAL", "groups");
    }
}
