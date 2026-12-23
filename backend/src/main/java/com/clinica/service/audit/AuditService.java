package com.clinica.service.audit;

import com.clinica.model.audit.AuditChainHead;
import com.clinica.model.audit.AuditLog;
import com.clinica.model.audit.AuditOutcome;
import com.clinica.repository.audit.AuditChainHeadRepository;
import com.clinica.repository.audit.AuditLogRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes the tamper-evident audit trail (docs/SECURITY_SPEC.md 7). Joins the caller's transaction, so if the
 * audit row cannot be written the business action rolls back with it (fail-closed).
 * Callers must never put passwords, TOTP codes or secrets, session ids or clinical text in {@code details}.
 */
@Service
public class AuditService {

    private static final char SEPARATOR = '\u001f'; // cannot appear in the hashed fields (JSON escapes control chars)

    private final AuditLogRepository auditLogs;
    private final AuditChainHeadRepository chainHead;
    private final JsonMapper json;
    private final Clock clock;

    public AuditService(AuditLogRepository auditLogs, AuditChainHeadRepository chainHead, JsonMapper json, Clock clock) {
        this.auditLogs = auditLogs;
        this.chainHead = chainHead;
        this.json = json;
        this.clock = clock;
    }

    /** Records an event for the current HTTP request (client address and session taken from it). */
    @Transactional
    public void record(String action, AuditOutcome outcome, Actor actor, String targetType, String targetId,
                       Map<String, ?> details) {
        String ip = null;
        String sessionId = null;
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            HttpServletRequest request = attrs.getRequest();
            ip = request.getRemoteAddr(); // not X-Forwarded-For: it is client-controlled without a trusted proxy
            HttpSession session = request.getSession(false);
            sessionId = session == null ? null : session.getId();
        }
        record(action, outcome, actor, targetType, targetId, details, ip, sessionId);
    }

    /** Records an event outside a request (for example a session timing out). */
    @Transactional
    public void record(String action, AuditOutcome outcome, Actor actor, String targetType, String targetId,
                       Map<String, ?> details, String ip, String sessionId) {
        AuditChainHead head = chainHead.lockHead(); // serializes appends
        String prevHash = head.getLastHash();
        Instant occurredAt = Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
        String detailsJson = details == null || details.isEmpty() ? null : canonicalJson(details);
        String sessionRef = sessionId == null ? null : sha256(sessionId);

        String rowHash = sha256(prevHash, occurredAt.toString(), str(actor.id()), actor.username(), actor.role(),
                action, targetType, targetId, outcome.name(), detailsJson, ip, sessionRef);

        auditLogs.save(new AuditLog(occurredAt, actor.id(), actor.username(), actor.role(), action, targetType,
                targetId, outcome, detailsJson, ip, sessionRef, prevHash, rowHash));
        head.setLastHash(rowHash);
    }

    /** Sorted keys, no whitespace: the same text goes into the hash and into the JSON column. */
    private String canonicalJson(Map<String, ?> details) {
        return json.writeValueAsString(new TreeMap<>(details));
    }

    private static String str(Object value) {
        return value == null ? null : value.toString();
    }

    static String sha256(String... parts) {
        StringBuilder joined = new StringBuilder();
        for (String part : parts) {
            joined.append(part == null ? "" : part).append(SEPARATOR);
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(joined.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every JVM ships SHA-256
        }
    }
}
