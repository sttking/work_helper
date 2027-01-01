package com.daquv.quvi.dto.notification;

/** 보내기 전 조건의 값. null 인 칸은 배포 기본값으로 돌린다. */
public record NotificationGuardrailsRequest(Integer duplicateWindowMinutes, Integer dailyCapPerRecipient,
                                            Integer maxEvidenceRows) {
}
