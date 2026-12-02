package com.ecotvy.application.image;

import com.ecotvy.common.error.ErrorCode;
import com.ecotvy.common.exception.BusinessException;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;

/**
 * 업로드된 바이트가 실제로 허용된 형식의 이미지인지 검사한다.
 *
 * <ol>
 *   <li>크기: 0바이트·최대 크기 초과 거부</li>
 *   <li>형식: 매직 바이트로 JPEG/PNG/GIF/WEBP만 허용 (HTML·SVG·스크립트를 image/jpeg로 속여 올리는 것 차단)</li>
 *   <li>해상도: 헤더의 가로·세로만 읽어 상한 검사 — 전체를 디코딩하지 않으므로
 *       작은 파일로 수 GB 메모리를 쓰게 하는 "압축 폭탄"을 디코딩 전에 거른다
 *       (WEBP는 JDK에 리더가 없어 헤더를 직접 읽는다)</li>
 * </ol>
 */
public final class ImageInspector {

    /** 한 변 최대 픽셀 */
    public static final int MAX_DIMENSION = 8000;
    /** 전체 최대 픽셀 수 (약 4천만 = 32bit 기준 160MB) */
    public static final long MAX_PIXELS = 40_000_000L;

    private ImageInspector() {
    }

    public record Inspected(ImageFormat format, int width, int height) {
    }

    public static Inspected inspect(byte[] bytes, long maxBytes) {
        if (bytes == null || bytes.length == 0) {
            throw new BusinessException(ErrorCode.INVALID_FILE_TYPE, "이미지 파일을 선택해 주세요");
        }
        if (bytes.length > maxBytes) {
            throw new BusinessException(ErrorCode.FILE_TOO_LARGE);
        }
        ImageFormat format = ImageFormat.detect(bytes)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_FILE_TYPE,
                        "JPEG, PNG, GIF, WEBP 이미지만 올릴 수 있습니다"));

        int[] size = format == ImageFormat.WEBP ? webpSize(bytes) : headerSize(bytes);
        if (size == null || size[0] <= 0 || size[1] <= 0) {
            throw new BusinessException(ErrorCode.INVALID_FILE_TYPE, "이미지 파일이 손상되었습니다");
        }
        if (size[0] > MAX_DIMENSION || size[1] > MAX_DIMENSION || (long) size[0] * size[1] > MAX_PIXELS) {
            throw new BusinessException(ErrorCode.FILE_TOO_LARGE, "이미지 해상도가 너무 큽니다");
        }
        return new Inspected(format, size[0], size[1]);
    }

    /** ImageIO 리더로 헤더만 읽어 가로·세로 (픽셀 디코딩 없음) */
    private static int[] headerSize(byte[] bytes) {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (in == null) return null;
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) return null;
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                return new int[]{reader.getWidth(0), reader.getHeight(0)};
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** WEBP(RIFF) 헤더의 VP8 / VP8L / VP8X 청크에서 가로·세로 */
    static int[] webpSize(byte[] b) {
        if (b.length < 30) return null;
        String chunk = new String(b, 12, 4, java.nio.charset.StandardCharsets.US_ASCII);
        switch (chunk) {
            case "VP8 " -> {
                // 프레임 시작 코드 9D 01 2A 다음 14비트씩
                if ((b[23] & 0xFF) != 0x9D || (b[24] & 0xFF) != 0x01 || (b[25] & 0xFF) != 0x2A) return null;
                int w = ((b[26] & 0xFF) | (b[27] & 0xFF) << 8) & 0x3FFF;
                int h = ((b[28] & 0xFF) | (b[29] & 0xFF) << 8) & 0x3FFF;
                return new int[]{w, h};
            }
            case "VP8L" -> {
                if ((b[20] & 0xFF) != 0x2F) return null;
                int bits = (b[21] & 0xFF) | (b[22] & 0xFF) << 8 | (b[23] & 0xFF) << 16 | (b[24] & 0xFF) << 24;
                return new int[]{(bits & 0x3FFF) + 1, ((bits >> 14) & 0x3FFF) + 1};
            }
            case "VP8X" -> {
                int w = ((b[24] & 0xFF) | (b[25] & 0xFF) << 8 | (b[26] & 0xFF) << 16) + 1;
                int h = ((b[27] & 0xFF) | (b[28] & 0xFF) << 8 | (b[29] & 0xFF) << 16) + 1;
                return new int[]{w, h};
            }
            default -> {
                return null;
            }
        }
    }
}
