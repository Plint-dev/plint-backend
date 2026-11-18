package com.plint.domain.user.dto;

/**
 * @param profileImageUrl 프로필 이미지 임시 링크 (없으면 null → 글자 아바타)
 */
public record AccountResponse(String name, String profileImageUrl) {
}
