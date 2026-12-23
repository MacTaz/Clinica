package com.clinica.repository.audit;

import com.clinica.model.audit.AuditLog;
import org.springframework.data.repository.Repository;

/** Save and read only (SECURITY_SPEC 7.5): no update or delete method exists, by design. */
public interface AuditLogRepository extends Repository<AuditLog, Long> {

    AuditLog save(AuditLog entry);

    long count();
}
