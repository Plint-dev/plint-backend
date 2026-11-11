package com.plint.infra.mail;

/**
 * 알림 메일 한 통 (templates/mail/notice.html)
 *
 * @param boxLabel 강조 상자 이름 (boxValue가 없으면 상자를 숨김)
 * @param note     버튼 아래 안내 한 줄 (없으면 null)
 */
public record NoticeMail(String to, String subject, String heading, String body,
                         String boxLabel, String boxValue, String buttonText, String buttonUrl, String note) {
}
