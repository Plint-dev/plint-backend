package com.plint.domain.figma.dto;

import java.time.OffsetDateTime;

/**
 * Figma 링크 하나 (FIG-02 목록의 카드 · FIG-03 보기)
 *
 * @param kind          DESIGN / PROTOTYPE / FIGJAM
 * @param embedUrl      보기 화면 iframe에 넣을 주소 (embed.figma.com)
 * @param fileName      피그마 파일 이름 (못 받았으면 null)
 * @param thumbnailUrl  미리보기 이미지 (비공개 파일 등으로 못 받았으면 null → "미리 볼 수 없어요")
 * @param previewable   미리보기를 받았는지
 * @param createdAt     추가한 시각 (+09:00)
 * @param editable      이름 바꾸기 · 삭제 가능 (추가한 사람 또는 팀 관리자)
 */
public record FigmaLinkResponse(Long figmaLinkId, String name, String url, String embedUrl, String kind,
                                String fileName, String thumbnailUrl, boolean previewable, Long createdById,
                                String createdByName, OffsetDateTime createdAt, boolean editable) {
}
