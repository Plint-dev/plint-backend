package com.plint.domain.task.dto;

public record TaskPerson(Long userId, String name) {

    public static TaskPerson of(Long userId, String name) {
        return userId == null ? null : new TaskPerson(userId, name);
    }
}
