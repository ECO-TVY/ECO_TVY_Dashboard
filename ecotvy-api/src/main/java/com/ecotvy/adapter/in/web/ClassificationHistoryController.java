package com.ecotvy.adapter.in.web;

import com.ecotvy.application.dto.ClassificationHistoryDto;
import com.ecotvy.application.dto.ClassificationStatsDto;
import com.ecotvy.application.port.in.ClassificationHistoryUseCase;
import com.ecotvy.common.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/history")
@RequiredArgsConstructor
public class ClassificationHistoryController {

    private final ClassificationHistoryUseCase classificationHistoryUseCase;

    @GetMapping
    public ResponseEntity<ApiResponse<List<ClassificationHistoryDto>>> getHistory(
            @AuthenticationPrincipal Long userId,
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "20") Integer size,
            @RequestParam(required = false) String wasteType) {
        List<ClassificationHistoryDto> result = classificationHistoryUseCase.getHistory(userId, page, size, wasteType);
        return ResponseEntity.ok(ApiResponse.success(result));
    }

    /** 내 분류 통계 (전체·신고 수, 종류별, 최근 12개월 월별). "/{id}"보다 구체적인 경로라 우선 매칭됨 */
    @GetMapping("/stats")
    public ResponseEntity<ApiResponse<ClassificationStatsDto>> getStats(@AuthenticationPrincipal Long userId) {
        return ResponseEntity.ok(ApiResponse.success(classificationHistoryUseCase.getStats(userId)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<ClassificationHistoryDto>> getHistoryById(
            @PathVariable Long id,
            @AuthenticationPrincipal Long userId) {
        ClassificationHistoryDto result = classificationHistoryUseCase.getHistoryById(id, userId);
        return ResponseEntity.ok(ApiResponse.success(result));
    }

    @PostMapping("/{id}/report")
    public ResponseEntity<ApiResponse<Void>> reportMisclassification(
            @PathVariable Long id,
            @AuthenticationPrincipal Long userId,
            @RequestParam String correctType) {
        classificationHistoryUseCase.reportMisclassification(id, userId, correctType);
        return ResponseEntity.ok(ApiResponse.success(null));
    }
}

