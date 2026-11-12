package com.plint.domain.task.dto;

import java.time.LocalDate;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 보낸 칸만 바뀜. parentId는 null을 보내면 상위 태스크 해제, 아예 안 보내면 그대로
 */
@Getter
@Setter
@NoArgsConstructor
public class TaskUpdateRequest {

    private String status;
    private Long assigneeId;
    private String role;
    private LocalDate startDate;
    private LocalDate endDate;
    private Long parentId;
    private String title;
    private String description;

    @JsonIgnore
    @Schema(hidden = true)
    @Setter(AccessLevel.NONE)
    private boolean parentIdSent;

    public void setParentId(Long parentId) {
        this.parentId = parentId;
        this.parentIdSent = true;
    }

    @JsonIgnore
    public boolean isEmpty() {
        return status == null && assigneeId == null && role == null && startDate == null && endDate == null
                && !parentIdSent && title == null && description == null;
    }
}
