package com.clinica.controller.admin;

import com.clinica.dto.admin.CreateUserRequest;
import com.clinica.dto.admin.CreatedUserResponse;
import com.clinica.dto.admin.DoctorOptionResponse;
import com.clinica.dto.admin.TemporaryPasswordResponse;
import com.clinica.dto.admin.UpdateUserRequest;
import com.clinica.dto.admin.UserResponse;
import com.clinica.security.AuthUser;
import com.clinica.service.admin.UserAdminService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Thin HTTP adapter for account administration; ADMIN only, enforced here and in SecurityConfig. */
@RestController
@RequestMapping("/api/admin")
@PreAuthorize("hasRole('ADMIN')")
public class AdminUserController {

    private final UserAdminService service;

    public AdminUserController(UserAdminService service) {
        this.service = service;
    }

    @GetMapping("/users")
    public List<UserResponse> list() {
        return service.list();
    }

    @PostMapping("/users")
    public ResponseEntity<CreatedUserResponse> create(@AuthenticationPrincipal AuthUser caller,
                                                      @Valid @RequestBody CreateUserRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(caller, request));
    }

    @PutMapping("/users/{id}")
    public UserResponse update(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id,
                               @Valid @RequestBody UpdateUserRequest request) {
        return service.update(caller, id, request);
    }

    @PostMapping("/users/{id}/disable")
    public UserResponse disable(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id) {
        return service.disable(caller, id);
    }

    @PostMapping("/users/{id}/enable")
    public UserResponse enable(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id) {
        return service.enable(caller, id);
    }

    @PostMapping("/users/{id}/unlock")
    public UserResponse unlock(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id) {
        return service.unlock(caller, id);
    }

    @PostMapping("/users/{id}/reset-password")
    public TemporaryPasswordResponse resetPassword(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id) {
        return service.resetPassword(caller, id);
    }

    @PostMapping("/users/{id}/reset-mfa")
    public UserResponse resetMfa(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id) {
        return service.resetMfa(caller, id);
    }

    @GetMapping("/doctor-options")
    public List<DoctorOptionResponse> doctorOptions() {
        return service.doctorOptions();
    }
}
