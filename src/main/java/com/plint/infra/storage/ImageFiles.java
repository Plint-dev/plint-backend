package com.plint.infra.storage;

/**
 * 올린 이미지의 종류를 파일 이름 · Content-Type이 아닌 앞부분 바이트(매직 넘버)로 확인
 */
public final class ImageFiles {

    public static final long MAX_BYTES = 5L * 1024 * 1024;

    private ImageFiles() {
    }

    /**
     * @return png · jpg · webp, 셋 다 아니면 null
     */
    public static String extension(byte[] bytes) {
        if (bytes.length >= 8 && (bytes[0] & 0xFF) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G') {
            return "png";
        }
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8 && (bytes[2] & 0xFF) == 0xFF) {
            return "jpg";
        }
        if (bytes.length >= 12 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') {
            return "webp";
        }
        return null;
    }
}
