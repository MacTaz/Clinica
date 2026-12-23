package com.clinica.model.audit;

import jakarta.persistence.*;
import java.time.Instant;

/** Append-only audit row (docs/SECURITY_SPEC.md 7.3). No setters after construction: rows are never edited. */
@Entity
@Table(name = "audit_log")
public class AuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    @Column(name = "actor_user_id", updatable = false)
    private Long actorUserId;

    @Column(name = "actor_username", updatable = false)
    private String actorUsername;

    @Column(name = "actor_role", updatable = false)
    private String actorRole;

    @Column(nullable = false, updatable = false)
    private String action;

    @Column(name = "target_type", updatable = false)
    private String targetType;

    @Column(name = "target_id", updatable = false)
    private String targetId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private AuditOutcome outcome;

    @Column(columnDefinition = "json", updatable = false)
    private String details;

    @Column(name = "ip_address", updatable = false)
    private String ipAddress;

    @Column(name = "session_ref", updatable = false)
    private String sessionRef;

    @Column(name = "prev_hash", nullable = false, updatable = false)
    private String prevHash;

    @Column(name = "row_hash", nullable = false, updatable = false)
    private String rowHash;

    protected AuditLog() {
    }

    public AuditLog(Instant occurredAt, Long actorUserId, String actorUsername, String actorRole, String action,
                    String targetType, String targetId, AuditOutcome outcome, String details, String ipAddress,
                    String sessionRef, String prevHash, String rowHash) {
        this.occurredAt = occurredAt;
        this.actorUserId = actorUserId;
        this.actorUsername = actorUsername;
        this.actorRole = actorRole;
        this.action = action;
        this.targetType = targetType;
        this.targetId = targetId;
        this.outcome = outcome;
        this.details = details;
        this.ipAddress = ipAddress;
        this.sessionRef = sessionRef;
        this.prevHash = prevHash;
        this.rowHash = rowHash;
    }

    public Long getId() { return id; }
    public Instant getOccurredAt() { return occurredAt; }
    public Long getActorUserId() { return actorUserId; }
    public String getActorUsername() { return actorUsername; }
    public String getActorRole() { return actorRole; }
    public String getAction() { return action; }
    public String getTargetType() { return targetType; }
    public String getTargetId() { return targetId; }
    public AuditOutcome getOutcome() { return outcome; }
    public String getDetails() { return details; }
    public String getIpAddress() { return ipAddress; }
    public String getSessionRef() { return sessionRef; }
    public String getPrevHash() { return prevHash; }
    public String getRowHash() { return rowHash; }
}
