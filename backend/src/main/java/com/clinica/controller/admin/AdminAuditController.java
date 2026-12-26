package com.clinica.controller.admin;

import com.clinica.dto.admin.AuditPageResponse;
import com.clinica.dto.admin.ChainVerificationResponse;
import com.clinica.security.AuthUser;
import com.clinica.service.audit.AuditAdminService;
import java.time.Instant;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Read-only audit log for the ADMIN. There is deliberately no endpoint that edits or deletes an entry. */
@RestController
@RequestMapping("/api/admin/audit-logs")
@PreAuthorize("hasRole('ADMIN')")
public class AdminAuditController {

    private final AuditAdminService service;

    public AdminAuditController(AuditAdminService service) {
        this.service = service;
    }

    @GetMapping
    public AuditPageResponse list(@AuthenticationPrincipal AuthUser caller,
                                  @RequestParam(required = false) Instant from,
                                  @RequestParam(required = false) Instant to,
                                  @RequestParam(required = false) String actor,
                                  @RequestParam(required = false) String action,
                                  @RequestParam(defaultValue = "0") int page,
                                  @RequestParam(defaultValue = "25") int size) {
        return service.search(caller, from, to, actor, action, page, size);
    }

    @GetMapping("/verify")
    public ChainVerificationResponse verify(@AuthenticationPrincipal AuthUser caller) {
        return service.verify(caller);
    }
}
