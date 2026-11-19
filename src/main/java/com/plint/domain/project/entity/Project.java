package com.plint.domain.project.entity;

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
 * 프로젝트. 기획서를 처음 올릴 때 만들어짐. 삭제(deleted_at)한 프로젝트는 엔티티 조회에서 빠짐
 */
@Getter
@Entity
@Table(name = "projects")
@SQLRestriction("deleted_at IS NULL")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Project extends BaseCreatedTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "project_id")
    private Long id;

    @Column(nullable = false)
    private Long teamId;

    @Column(nullable = false)
    private String name;

    public Project(Long teamId, String name) {
        this.teamId = teamId;
        this.name = name;
    }
}
