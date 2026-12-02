package com.ecotvy.application.port.in;

import com.ecotvy.application.dto.ClassificationResult;

public interface ClassifyWasteUseCase {

    /** 한 장당 최대 업로드 크기 (spring.servlet.multipart.max-file-size와 맞출 것) */
    long MAX_UPLOAD_BYTES = 10L * 1024 * 1024;

    /**
     * @param imageBytes 업로드된 원본 바이트. 형식(매직 바이트)·해상도를 여기서 검증한다
     */
    ClassificationResult classifyWaste(Long userId, byte[] imageBytes);
}
