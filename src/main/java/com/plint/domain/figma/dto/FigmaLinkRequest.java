package com.plint.domain.figma.dto;

/**
 * Figma 링크 추가 (FIG-04) · 이름 바꾸기 (FIG-05). 이름 바꾸기는 name만 씀
 *
 * @param url  피그마 파일 링크 (디자인 · 프로토타입 · FigJam)
 * @param name 보여 줄 이름 (100자까지). 추가할 때 비우면 피그마 파일 이름
 */
public record FigmaLinkRequest(String url, String name) {
}
