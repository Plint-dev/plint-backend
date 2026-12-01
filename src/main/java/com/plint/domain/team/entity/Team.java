package com.plint.domain.team.entity;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.SQLRestriction;

import com.plint.global.entity.BaseCreatedTimeEntity;

/**
 * 팀 (권한 단위). 요약 메일 시간 · 방해 금지 시간은 알림 기능에서 매핑. 해체(deleted_at)한 팀은 엔티티 조회에서 빠짐
 */
@Getter
@Entity
@Table(name = "teams")
@SQLRestriction("deleted_at IS NULL")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Team extends BaseCreatedTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "team_id")
    private Long id;

    @Column(nullable = false)
    private String name;

    /**
     * 로고 파일 저장 위치 (응답에서는 임시 링크로 바꿈)
     */
    private String logoKey;

    /**
     * 회사 색상 (#RRGGBB 소문자). 없으면 기본 색
     */
    private String brandColor;

    /**
     * 팀 도메인 (예: company.com). 있으면 이 도메인 메일 계정이 초대를 수락해 바로 합류, 없으면 메일을 정한 초대만
     */
    private String emailDomain;

    /**
     * 기본 이름("이름의 팀")에서 처음 바꾼 때. 한 번 정하면 되돌려도 시작하기의 팀 이름 단계는 끝난 것 (TC-5)
     */
    private LocalDateTime namedAt;

    public Team(String name, String emailDomain) {
        this.name = name;
        this.emailDomain = emailDomain;
    }

    public void rename(String name) {
        this.name = name;
    }

    /**
     * 기본 이름이 아닌 이름을 처음 정했을 때만 기록
     */
    public void markNamed() {
        if (namedAt == null) {
            namedAt = LocalDateTime.now();
        }
    }

    public boolean isNamed() {
        return namedAt != null;
    }

    public void changeLogo(String logoKey) {
        this.logoKey = logoKey;
    }

    public void removeLogo() {
        this.logoKey = null;
    }

    public void changeBrandColor(String brandColor) {
        this.brandColor = brandColor;
    }

    public void changeEmailDomain(String emailDomain) {
        this.emailDomain = emailDomain;
    }
}
