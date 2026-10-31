package com.plint.domain.team.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.plint.global.entity.BaseCreatedTimeEntity;

/**
 * 팀 (권한 단위). 요약 메일 시간 · 방해 금지 시간은 알림 기능에서 매핑
 */
@Getter
@Entity
@Table(name = "teams")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Team extends BaseCreatedTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "team_id")
    private Long id;

    @Column(nullable = false)
    private String name;

    private String logoUrl;

    public Team(String name) {
        this.name = name;
    }

    public void rename(String name) {
        this.name = name;
    }

    public void removeLogo() {
        this.logoUrl = null;
    }
}
