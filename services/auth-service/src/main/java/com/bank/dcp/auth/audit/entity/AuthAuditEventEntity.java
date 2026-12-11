package com.bank.dcp.auth.audit.entity;

import com.bank.dcp.auth.user.entity.UserEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "auth_audit_events")
public class AuthAuditEventEntity {
    @Id
    @UuidGenerator
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "actor_user_id")
    private UserEntity actorUser;

    @Column(name = "username_snapshot", length = 64)
    private String usernameSnapshot;

    @Column(name = "event_type", nullable = false, length = 40)
    private String eventType;

    @Column(name = "outcome", nullable = false, length = 16)
    private String outcome;

    @org.hibernate.annotations.ColumnTransformer(write = "cast(? as inet)")
    @Column(name = "ip", columnDefinition = "inet")
    private String ip;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "details", columnDefinition = "jsonb")
    private Map<String, Object> details;

    protected AuthAuditEventEntity() {
    }

    public static AuthAuditEventEntity create(UserEntity actorUser, String usernameSnapshot,
                                               String eventType, String outcome, String ip,
                                               Map<String, Object> details) {
        AuthAuditEventEntity event = new AuthAuditEventEntity();
        event.actorUser = actorUser;
        event.usernameSnapshot = usernameSnapshot;
        event.eventType = eventType;
        event.outcome = outcome;
        event.ip = ip;
        event.details = details;
        return event;
    }

    @PrePersist
    protected void onCreate() {
        if (occurredAt == null) {
            occurredAt = Instant.now();
        }
    }

    public UUID getId() { return id; }
    public UserEntity getActorUser() { return actorUser; }
    public void setActorUser(UserEntity actorUser) { this.actorUser = actorUser; }
    public String getUsernameSnapshot() { return usernameSnapshot; }
    public void setUsernameSnapshot(String usernameSnapshot) { this.usernameSnapshot = usernameSnapshot; }
    public String getEventType() { return eventType; }
    public void setEventType(String eventType) { this.eventType = eventType; }
    public String getOutcome() { return outcome; }
    public void setOutcome(String outcome) { this.outcome = outcome; }
    public String getIp() { return ip; }
    public void setIp(String ip) { this.ip = ip; }
    public Instant getOccurredAt() { return occurredAt; }
    public Map<String, Object> getDetails() { return details; }
    public void setDetails(Map<String, Object> details) { this.details = details; }
}
