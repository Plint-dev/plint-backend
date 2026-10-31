package com.plint.domain.project.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.plint.domain.project.entity.Project;

public interface ProjectRepository extends JpaRepository<Project, Long> {
}
