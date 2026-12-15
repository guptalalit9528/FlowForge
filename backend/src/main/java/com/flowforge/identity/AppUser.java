package com.flowforge.identity;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.BatchSize;

@Entity
@Table(name = "app_user")
class AppUser {

    @Id
    private UUID id;

    @Column(nullable = false, length = 254, updatable = false)
    private String email;

    @Column(name = "display_name", nullable = false, length = 160)
    private String displayName;

    @Column(name = "password_hash")
    private String passwordHash;

    @Column(nullable = false)
    private boolean enabled;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Version
    private Long version;

    @ManyToMany
    @BatchSize(size = 50)
    @JoinTable(name = "user_role", schema = "flowforge", joinColumns = @JoinColumn(name = "user_id"),
            inverseJoinColumns = @JoinColumn(name = "role_id"))
    private Set<AppRole> roles = new HashSet<>();

    protected AppUser() {
    }

    AppUser(String email, String displayName, String passwordHash, Instant createdAt, Set<AppRole> roles) {
        this.id = UUID.randomUUID();
        this.email = email;
        this.displayName = displayName;
        this.passwordHash = passwordHash;
        this.createdAt = createdAt;
        this.enabled = true;
        this.roles.addAll(roles);
    }

    UUID id() { return id; }

    String email() { return email; }

    String displayName() { return displayName; }

    String passwordHash() { return passwordHash; }

    boolean enabled() { return enabled; }

    Instant createdAt() { return createdAt; }

    Set<RoleCode> roleCodes() {
        return roles.stream().map(AppRole::code).collect(Collectors.toUnmodifiableSet());
    }

    void setPasswordHash(String hash) {
        this.passwordHash = hash;
    }

    void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    void replaceRoles(Set<AppRole> replacement) {
        roles.retainAll(replacement);
        roles.addAll(replacement);
    }
}
