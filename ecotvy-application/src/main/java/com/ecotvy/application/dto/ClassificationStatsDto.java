package com.ecotvy.application.dto;

import java.util.List;

/**
 * 내 분류 통계 (GET /api/history/stats).
 *
 * @param total     전체 분류 수
 * @param reported  오분류로 신고한 수
 * @param byType    종류별 수 (많은 순, 0건인 종류 제외)
 * @param monthly   최근 12개월 월별 수 (오래된 달 → 최근 달, 0건인 달도 포함)
 */
public record ClassificationStatsDto(long total, long reported, List<TypeCount> byType, List<MonthCount> monthly) {

    public record TypeCount(String wasteType, String displayName, long count) {
    }

    /** @param month "2026-12" 형식 */
    public record MonthCount(String month, long count) {
    }
}
