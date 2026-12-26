package com.clinica.repository.audit;

import com.clinica.model.audit.AuditLog;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Save and read only (SECURITY_SPEC 7.5): no update or delete method exists, by design. */
public interface AuditLogRepository extends Repository<AuditLog, Long> {

    AuditLog save(AuditLog entry);

    long count();

    @Query("""
            select a from AuditLog a
            where (:from is null or a.occurredAt >= :from)
              and (:to is null or a.occurredAt < :to)
              and (:actor is null or a.actorUsername = :actor)
              and (:action is null or a.action = :action)
            order by a.id desc
            """)
    Page<AuditLog> search(@Param("from") Instant from, @Param("to") Instant to, @Param("actor") String actor,
                          @Param("action") String action, Pageable pageable);

    /** Next batch of the chain in insertion order, for verification. */
    List<AuditLog> findTop500ByIdGreaterThanOrderByIdAsc(Long id);
}
