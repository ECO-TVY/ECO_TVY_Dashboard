package com.ecotvy.application.port.out;

import com.ecotvy.domain.waste.Classification;
import com.ecotvy.domain.waste.WasteType;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface ClassificationRepositoryPort {
    Classification save(Classification classification);
    Optional<Classification> findById(Long id);
    List<Classification> findByUserIdOrderByCreateDtDesc(Long userId, Integer page, Integer size);
    List<Classification> findByUserIdAndWasteTypeOrderByCreateDtDesc(Long userId, WasteType wasteType, Integer page, Integer size);
    Long countByUserId(Long userId);

    /** 사용자의 종류별 분류 수 (DB에서 GROUP BY로 집계) */
    Map<WasteType, Long> countByWasteType(Long userId);

    /** since 이후 사용자의 월별 분류 수 (DB에서 GROUP BY로 집계, 0건인 달은 없음) */
    Map<YearMonth, Long> countByMonthSince(Long userId, LocalDateTime since);

    /** 사용자가 오분류로 신고한 기록 수 */
    long countReportedByUserId(Long userId);
}

