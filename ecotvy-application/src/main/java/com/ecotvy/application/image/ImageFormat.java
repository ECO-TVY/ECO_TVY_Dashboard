package com.ecotvy.application.image;

import java.util.Optional;

/**
 * 업로드를 허용하는 이미지 형식.
 * 형식은 클라이언트가 보낸 파일 이름·Content-Type이 아니라 파일 앞부분의 시그니처(매직 바이트)로 판별한다.
 * 저장 시 확장자·Content-Type도 여기서 정한다 (사용자가 보낸 값은 쓰지 않음).
 */
public enum ImageFormat {
    JPEG(".jpg", "image/jpeg"),
    PNG(".png", "image/png"),
    GIF(".gif", "image/gif"),
    WEBP(".webp", "image/webp");

    private final String extension;
    private final String contentType;

    ImageFormat(String extension, String contentType) {
        this.extension = extension;
        this.contentType = contentType;
    }

    public String extension() {
        return extension;
    }

    public String contentType() {
        return contentType;
    }

    /** 매직 바이트로 형식 판별. 허용 형식이 아니면 empty */
    public static Optional<ImageFormat> detect(byte[] b) {
        if (b == null || b.length < 12) {
            return Optional.empty();
        }
        if (u(b[0]) == 0xFF && u(b[1]) == 0xD8 && u(b[2]) == 0xFF) {
            return Optional.of(JPEG);
        }
        if (u(b[0]) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G'
                && u(b[4]) == 0x0D && u(b[5]) == 0x0A && u(b[6]) == 0x1A && u(b[7]) == 0x0A) {
            return Optional.of(PNG);
        }
        if (b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8' && (b[4] == '7' || b[4] == '9') && b[5] == 'a') {
            return Optional.of(GIF);
        }
        if (b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
            return Optional.of(WEBP);
        }
        return Optional.empty();
    }

    private static int u(byte v) {
        return v & 0xFF;
    }
}
