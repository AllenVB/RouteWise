package com.routewise.user;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Account record. Schema owned by Liquibase. */
@Entity
@Table(name = "users")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String email;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Column(name = "full_name", nullable = false)
    private String fullName;

    private String phone;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Role role;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at")
    private Instant updatedAt;

    protected User() {}

    /**
     * Sipariş ekranından girilen müşteri: giriş yapamayan alıcı kaydı
     * ({@code active = false}). Hesabı yoktur; adı ve telefonu siparişte görünür.
     */
    public static User customerWithoutLogin(String email, String unusablePasswordHash, String fullName,
                                            String phone) {
        User u = new User();
        u.email = email;
        u.passwordHash = unusablePasswordHash;
        u.fullName = fullName;
        u.phone = phone;
        u.role = Role.RECIPIENT;
        u.active = false;
        return u;
    }

    public Long getId() { return id; }
    public String getEmail() { return email; }
    public String getPasswordHash() { return passwordHash; }
    public String getFullName() { return fullName; }
    public String getPhone() { return phone; }
    public Role getRole() { return role; }
    public boolean isActive() { return active; }
}
