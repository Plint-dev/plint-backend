package com.plint.domain.matching.dto;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import com.plint.domain.matching.dto.JobPostRequest.RoleCount;

/**
 * 모집 공고 수정 · 마감 (MAT-05). 보낸 칸만 바뀜 (null = 그대로).
 * 기간(periodStart · periodEnd)만 예외: 보낸 칸은 null도 그대로 저장 (null = 미정), 안 보낸 칸은 그대로
 *
 * <p>보낸 칸과 안 보낸 칸을 나누려고 record 대신 setter로 받음
 * <ul>
 *     <li>title: 공고 제목 (60자 이하, 올린 공고는 비울 수 없음)</li>
 *     <li>periodStart · periodEnd: 'YYYY-MM'</li>
 *     <li>status: OPEN (임시 저장한 공고 올리기) / CLOSED (모집 마감)</li>
 * </ul>
 */
public class JobPostUpdateRequest {

    private List<RoleCount> roles;
    private String title;
    private String intro;
    private YearMonth periodStart;
    private YearMonth periodEnd;
    private boolean periodStartSent;
    private boolean periodEndSent;
    private String workType;
    private List<String> skills;
    private List<String> questions;
    private Boolean hasInterview;
    private LocalDate deadline;
    private String status;

    public JobPostUpdateRequest() {
    }

    public List<RoleCount> roles() {
        return roles;
    }

    public String title() {
        return title;
    }

    public String intro() {
        return intro;
    }

    public YearMonth periodStart() {
        return periodStart;
    }

    public YearMonth periodEnd() {
        return periodEnd;
    }

    public boolean periodStartSent() {
        return periodStartSent;
    }

    public boolean periodEndSent() {
        return periodEndSent;
    }

    public String workType() {
        return workType;
    }

    public List<String> skills() {
        return skills;
    }

    public List<String> questions() {
        return questions;
    }

    public Boolean hasInterview() {
        return hasInterview;
    }

    public LocalDate deadline() {
        return deadline;
    }

    public String status() {
        return status;
    }

    public void setRoles(List<RoleCount> roles) {
        this.roles = roles;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public void setIntro(String intro) {
        this.intro = intro;
    }

    public void setPeriodStart(YearMonth periodStart) {
        this.periodStart = periodStart;
        this.periodStartSent = true;
    }

    public void setPeriodEnd(YearMonth periodEnd) {
        this.periodEnd = periodEnd;
        this.periodEndSent = true;
    }

    public void setWorkType(String workType) {
        this.workType = workType;
    }

    public void setSkills(List<String> skills) {
        this.skills = skills;
    }

    public void setQuestions(List<String> questions) {
        this.questions = questions;
    }

    public void setHasInterview(Boolean hasInterview) {
        this.hasInterview = hasInterview;
    }

    public void setDeadline(LocalDate deadline) {
        this.deadline = deadline;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
