package com.plint.domain.figma.dto;

/**
 * 링크 확인 (FIG-01). 저장하지 않고 링크 추가 창의 자동 채움에만 씀
 *
 * @param kind         DESIGN / PROTOTYPE / FIGJAM (링크 주소로 판단)
 * @param fileName     피그마 파일 이름 (못 받으면 null)
 * @param thumbnailUrl 미리보기 이미지 (못 받으면 null)
 * @param previewable  미리보기를 받았는지. false면 "링크가 있는 누구나 보기" 공유 안내
 */
public record FigmaPreviewResponse(String kind, String fileName, String thumbnailUrl, boolean previewable) {
}
