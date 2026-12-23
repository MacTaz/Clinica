package com.clinica.dto.admin;

import com.clinica.model.audit.AuditLog;
import java.time.Instant;
import java.util.Map;

/** One audit row for the viewer. The session reference and hashes stay server-side. */
public record AuditLogResponse(Long id, Instant occurredAt, Long actorUserId, String actorUsername, String actorRole,
                               String action, String targetType, String targetId, String outcome,
                               Map<String, Object> details, String ipAddress) {

    public static AuditLogResponse of(AuditLog row, Map<String, Object> details) {
        return new AuditLogResponse(row.getId(), row.getOccurredAt(), row.getActorUserId(), row.getActorUsername(),
                row.getActorRole(), row.getAction(), row.getTargetType(), row.getTargetId(), row.getOutcome().name(),
                details, row.getIpAddress());
    }
}
