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
        String sessionRef = sessionId == null ? null : sha256Hex(sessionId); // never the raw session id

        String rowHash = rowHash(prevHash, occurredAt, actor.id(), actor.username(), actor.role(), action, targetType,
                targetId, outcome, detailsJson, ip, sessionRef);

        auditLogs.save(new AuditLog(occurredAt, actor.id(), actor.username(), actor.role(), action, targetType,
                targetId, outcome, detailsJson, ip, sessionRef, prevHash, rowHash));
        head.setLastHash(rowHash);
    }

    /** Sorted keys, no whitespace: the same text goes into the hash and into the JSON column. */
    private String canonicalJson(Map<String, ?> details) {
        return json.writeValueAsString(new TreeMap<>(details));
    }

    /**
     * What MySQL's JSON column hands back is reformatted (spaces, key order), so the stored text is parsed and
     * written out in the canonical form again before it is hashed.
     */
    @SuppressWarnings("unchecked")
    String canonicalize(String storedDetails) {
        if (storedDetails == null) {
            return null;
        }
        return json.writeValueAsString(json.readValue(storedDetails, TreeMap.class));
    }

    /** SHA-256(prev_hash || canonical row fields), the chain link of docs/SECURITY_SPEC.md 7.5. */
    static String rowHash(String prevHash, Instant occurredAt, Long actorUserId, String actorUsername, String actorRole,
                          String action, String targetType, String targetId, AuditOutcome outcome, String detailsJson,
                          String ip, String sessionRef) {
        String[] parts = {prevHash, occurredAt.toString(), actorUserId == null ? null : actorUserId.toString(),
                actorUsername, actorRole, action, targetType, targetId, outcome.name(), detailsJson, ip, sessionRef};
        StringBuilder joined = new StringBuilder();
        for (String part : parts) {
            joined.append(part == null ? "" : part).append(SEPARATOR);
        }
        return sha256Hex(joined.toString());
    }

    static String sha256Hex(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every JVM ships SHA-256
        }
    }
}
