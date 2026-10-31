package com.plint.domain.user.entity;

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

import com.plint.global.entity.BaseTimeEntity;

/**
 * 회원. 프로필 컬럼(roles · skills 등)은 사용하는 기능을 만들 때 매핑
 */
@Getter
@Entity
@Table(name = "users")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "user_id")
    private Long id;

    @Column(nullable = false)
    private String email;

    private String passwordHash;

    @Column(nullable = false)
    private String name;

    private String googleSub;

    private LocalDateTime emailVerifiedAt;

    private User(String email, String passwordHash, String name) {
        this.email = email;
        this.passwordHash = passwordHash;
        this.name = name;
    }

    public static User createWithEmail(String email, String passwordHash, String name) {
        return new User(email, passwordHash, name);
    }

    /**
     * 메일 인증 전에 같은 이메일로 다시 가입하면 이름 · 비밀번호를 새로 받은 값으로 바꿈
     */
    public void replaceUnverifiedSignup(String name, String passwordHash) {
        this.name = name;
        this.passwordHash = passwordHash;
    }

    public boolean isEmailVerified() {
        return emailVerifiedAt != null;
    }

    public void verifyEmail(LocalDateTime verifiedAt) {
        this.emailVerifiedAt = verifiedAt;
    }
}
