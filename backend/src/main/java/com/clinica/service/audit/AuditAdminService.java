package com.clinica.service.audit;

import com.clinica.dto.admin.AuditLogResponse;
import com.clinica.dto.admin.AuditPageResponse;
import com.clinica.dto.admin.ChainVerificationResponse;
import com.clinica.exception.InvalidRecordDataException;
import com.clinica.model.audit.AuditChainHead;
import com.clinica.model.audit.AuditLog;
import com.clinica.model.audit.AuditOutcome;
import com.clinica.repository.audit.AuditChainHeadRepository;
import com.clinica.repository.audit.AuditLogRepository;
import com.clinica.security.AuthUser;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Read-only access to the audit trail for the admin (docs/SECURITY_SPEC.md 7 and 8.1). Looking at the log is
 * itself audited, in the same transaction, so a view that cannot be recorded is not served.
 */
@Service
public class AuditAdminService {

    static final int MAX_PAGE_SIZE = 100;
    private static final String GENESIS_HASH = "0".repeat(64);

    private final AuditLogRepository logs;
    private final AuditChainHeadRepository head;
    private final AuditService audit;
    private final JsonMapper json;

    public AuditAdminService(AuditLogRepository logs, AuditChainHeadRepository head, AuditService audit, JsonMapper json) {
        this.logs = logs;
        this.head = head;
        this.audit = audit;
        this.json = json;
    }

    @Transactional
    public AuditPageResponse search(AuthUser caller, Instant from, Instant to, String actor, String action, int page,
                                    int size) {
        if (from != null && to != null && !from.isBefore(to)) {
            throw new InvalidRecordDataException("The start of the date range must be before its end.");
        }
        actor = blankToNull(actor);
        action = blankToNull(action);
        Page<AuditLog> result = logs.search(from, to, actor, action,
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE)));

        Map<String, Object> viewed = new LinkedHashMap<>();
        viewed.put("results", result.getNumberOfElements());
        viewed.put("page", result.getNumber());
        if (from != null) viewed.put("from", from.toString());
        if (to != null) viewed.put("to", to.toString());
        if (actor != null) viewed.put("actor", actor);
        if (action != null) viewed.put("action", action);
        audit.record("AUDIT_LOG_VIEWED", AuditOutcome.SUCCESS, Actor.of(caller), null, null, viewed);

        List<AuditLogResponse> rows = result.getContent().stream()
                .map(row -> AuditLogResponse.of(row, parse(row.getDetails()))).toList();
        return new AuditPageResponse(rows, result.getNumber(), result.getSize(), result.getTotalElements(),
                result.getTotalPages());
    }

    /**
     * Recomputes every row's hash and link from the first row, and checks the last hash against the chain head.
     * Reads run on one snapshot (the head is read first) so rows appended meanwhile do not look like tampering.
     */
    @Transactional
    public ChainVerificationResponse verify(AuthUser caller) {
        AuditChainHead current = head.findById(1).orElseThrow(() -> new IllegalStateException("audit_chain_head is missing"));
        String expectedHead = current.getLastHash();

        String previous = GENESIS_HASH;
        long checked = 0;
        long lastId = 0;
        Long brokenId = null;
        String reason = null;

        scan:
        while (true) {
            List<AuditLog> batch = logs.findTop500ByIdGreaterThanOrderByIdAsc(lastId);
            if (batch.isEmpty()) {
                break;
            }
            for (AuditLog row : batch) {
                lastId = row.getId();
                if (!previous.equals(row.getPrevHash())) {
                    brokenId = row.getId();
                    reason = "A row is missing or was altered: its link to the previous row does not match.";
                    break scan;
                }
                String expected = AuditService.rowHash(row.getPrevHash(), row.getOccurredAt(), row.getActorUserId(),
                        row.getActorUsername(), row.getActorRole(), row.getAction(), row.getTargetType(),
                        row.getTargetId(), row.getOutcome(), audit.canonicalize(row.getDetails()), row.getIpAddress(),
                        row.getSessionRef());
                if (!expected.equals(row.getRowHash())) {
                    brokenId = row.getId();
                    reason = "The contents of this row do not match its hash.";
                    break scan;
                }
                previous = row.getRowHash();
                checked++;
            }
        }
        if (brokenId == null && !previous.equals(expectedHead)) {
            brokenId = lastId == 0 ? null : lastId;
            reason = "The newest rows are missing: the last row does not match the recorded end of the chain.";
        }

        ChainVerificationResponse result = new ChainVerificationResponse(reason == null, checked, brokenId, reason);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("valid", result.valid());
        details.put("checked", checked);
        if (brokenId != null) details.put("firstBrokenId", brokenId);
        audit.record("AUDIT_CHAIN_VERIFIED", result.valid() ? AuditOutcome.SUCCESS : AuditOutcome.FAILURE,
                Actor.of(caller), null, null, details);
        return result;
    }

    private Map<String, Object> parse(String storedDetails) {
        if (storedDetails == null) {
            return null;
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> map = json.readValue(storedDetails, LinkedHashMap.class);
        return map;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
