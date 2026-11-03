package com.plint.domain.issue.dto;

public record IssuePerson(Long userId, String name) {

    public static IssuePerson of(Long userId, String name) {
        return userId == null ? null : new IssuePerson(userId, name);
    }
}
