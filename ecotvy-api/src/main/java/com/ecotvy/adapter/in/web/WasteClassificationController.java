package com.ecotvy.adapter.in.web;

import com.ecotvy.application.dto.ClassificationResult;
import com.ecotvy.application.port.in.ClassifyWasteUseCase;
import com.ecotvy.common.error.ErrorCode;
import com.ecotvy.common.exception.BusinessException;
import com.ecotvy.common.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

@RestController
@RequestMapping("/api/waste")
@RequiredArgsConstructor
public class WasteClassificationController {

    private final ClassifyWasteUseCase classifyWasteUseCase;

    @PostMapping("/classify")
    public ResponseEntity<ApiResponse<ClassificationResult>> classifyWaste(
            @RequestParam("image") MultipartFile imageFile,
            @AuthenticationPrincipal Long userId) {

        // 파일 이름·Content-Type은 클라이언트가 마음대로 정할 수 있으므로 넘기지 않는다 — 형식은 서비스가 바이트로 판별
        if (imageFile == null || imageFile.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_FILE_TYPE, "이미지 파일을 선택해 주세요");
        }
        if (imageFile.getSize() > ClassifyWasteUseCase.MAX_UPLOAD_BYTES) {
            throw new BusinessException(ErrorCode.FILE_TOO_LARGE);
        }
        byte[] bytes;
        try {
            bytes = imageFile.getBytes();
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.FILE_UPLOAD_FAILED, ErrorCode.FILE_UPLOAD_FAILED.getMessage(), e);
        }
        ClassificationResult result = classifyWasteUseCase.classifyWaste(userId, bytes);
        return ResponseEntity.ok(ApiResponse.success(result));
    }
}

