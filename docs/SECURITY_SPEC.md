# Clinica Security Enhancement — Implementation Spec

> **For Claude Code and the team.** This is the single source of truth for the Phase 2 security work on Clinica.
> Every decision below was agreed by the group after the Phase 1 panel feedback (December 2026).
> If code and this file disagree, this file wins. If something here is unclear or missing, **stop and ask** rather than guess.
> Items under [Open decisions](#13-open-decisions-do-not-implement-until-confirmed) must not be implemented until confirmed.

---

## 1. Context

Clinica is a clinic management web app for a **single small outpatient clinic** (patients, doctors, weekly schedules, 30-minute appointments, payments).

- **Backend:** Java 21, Spring Boot 4.1 (Web, Data JPA, Validation), Maven wrapper. Package root `com.clinica` with layers `controller/`, `service/`, `repository/`, `model/`, `dto/`, `exception/`, `config/`, `client/`.
- **Frontend:** React 19 + Vite, plain `fetch` through `frontend/src/api/client.js`. Screens in `frontend/src/screens/*`.
- **Database:** MySQL 8.4 (Docker Compose). Schema is owned by `backend/src/main/resources/schema.sql`, which runs on **every** startup (`spring.sql.init.mode=always`, `ddl-auto=none`). All schema changes go there as idempotent statements (follow the existing `information_schema` check pattern).
- **Errors:** all API errors use the existing `ApiError {status, message}` shape via `GlobalExceptionHandler`. Keep that shape for 401/403 too.

**Current security state (before this work):** no login, no roles, no sessions, no audit trail. Every `/api/**` endpoint is public. Doctor salary and patient medical history are returned to anyone.

**Goal:** add authentication (password + TOTP), server-enforced role-based access control, secure sessions with idle/absolute timeouts, account lockout, and a tamper-evident audit log of all security-relevant actions. Data is fictitious test data only.

---

## 2. Scope

**In scope**
- Outpatient, scheduled visits only.
- Staff accounts for three roles: `ADMIN`, `RECEPTIONIST`, `DOCTOR`.
- Everything in sections 3–10.

**Explicitly out of scope (document as future work, do not build)**
- Emergency "break-the-glass" access.
- Patient self-service portal.
- PayMongo online checkout and webhook (see §11; must be **disabled**).
- Encryption at rest, backups/restore, database network hardening, HTTPS deployment.
- Email/SMS delivery of any kind.

---

## 3. Roles and who they represent

| Role | Real-world person | Purpose |
| --- | --- | --- |
| `ADMIN` | **Clinic manager / owner**, appointed by the clinic as the accountable party | Security administration only: user accounts, roles, password resets, MFA resets, unlocks, audit log. **No access to any patient or clinical data.** |
| `RECEPTIONIST` | Front-desk staff | Runs clinic operations: patients, doctors and schedules, booking, completing, cancelling, payments. Has the **most functions**, but **no medical history**. |
| `DOCTOR` | Clinic physician; account linked 1:1 to a `doctors` record | Clinical work for **linked patients only**. |

Notes for the paper (not code): the owner or the Data Protection Officer reviews the audit log, including the admin's own actions. An outside IT contractor, if any, maintains the server/database outside the application and gets no application account.

---

## 4. Permission matrix (enforced on the server)

Legend: ✅ allowed · ❌ denied (HTTP 403) · "linked" = see §4.2

| Capability | ADMIN | RECEPTIONIST | DOCTOR |
| --- | --- | --- | --- |
| Log in, change own password, enroll TOTP | ✅ | ✅ | ✅ |
| Dashboard | Admin dashboard (users, lockouts, recent security events). No patient data | Operational dashboard | Own schedule and today's own appointments |
| List patients | ❌ | ✅ (non-archived; archived via filter) | linked only |
| View patient demographics, contact, insurance | ❌ | ✅ | linked only |
| View patient ailment / visit reason | ❌ | ✅ | linked only |
| View patient medical history / background | ❌ | ❌ (field omitted from responses) | linked only |
| Register / edit patient (name, age, contact, ailment, insurance) | ❌ | ✅ | ❌ |
| Set or replace medical background | ❌ | ❌ | linked only (see Open decision D2) |
| Append medical-history entry | ❌ | ❌ | linked only |
| Archive / restore patient | ❌ | ✅ | ❌ |
| Hard-delete patient | ❌ | ❌ | ❌ (endpoint removed) |
| List doctors and schedules | Minimal list for account linking only: `id`, `name` | ✅ | ✅ (read-only) |
| Register / edit doctor, edit weekly schedule | ❌ | ✅ | ❌ |
| Delete doctor (existing rule: blocked if appointments exist) | ❌ | ✅ | ❌ |
| Doctor salary | — | — | — (**field removed from the system**, §9.4) |
| Check availability, book appointment | ❌ | ✅ | ❌ |
| List appointments | ❌ | ✅ (all) | own only |
| Mark appointment completed | ❌ | ✅ (any) | own only |
| Cancel appointment | ❌ | ✅ (any status; see Open decision D1) | ❌ |
| Record payment / list payments | ❌ | ✅ | ❌ |
| Manage users (create, edit, disable/enable, change role, link doctor) | ✅ | ❌ | ❌ |
| Reset another user's password / reset MFA / unlock | ✅ (not on own account) | ❌ | ❌ |
| View audit log, verify hash chain | ✅ (read-only) | ❌ | ❌ |
| Edit or delete audit entries | ❌ | ❌ | ❌ (no endpoint exists) |

### 4.1 Enforcement rules
1. **Deny by default.** `SecurityFilterChain` ends with `anyRequest().denyAll()`. Every endpoint must be explicitly mapped.
2. **Two layers:** URL/method rules in `SecurityFilterChain` **and** `@PreAuthorize` (with `@EnableMethodSecurity`) on controller or service methods.
3. **Object-level checks live in services.** A DOCTOR's access to a patient or appointment is checked in the service layer against the authenticated user's linked `doctor_id`, never against an ID supplied by the client.
4. **Field-level filtering happens on the server.** Build role-specific response DTOs (e.g. `PatientResponse` without `medicalHistory` for RECEPTIONIST). Hiding fields in React is never the control.
5. Applies equally to list, detail and nested responses (e.g. appointment responses must not leak history).
6. The ADMIN cannot change their own role, disable their own account, reset their own password/MFA through the admin endpoints, or remove the last enabled ADMIN.

### 4.2 Doctor–patient link ("care relationship")
- A DOCTOR may access a patient **if and only if** at least one appointment exists between that doctor and that patient, in **any** status (`SCHEDULED`, `COMPLETED`, `PAID`).
- **No expiry.** The link lasts as long as such an appointment exists.
- Missing, disabled or deleted doctor link on the user account → all DOCTOR data access denied.
- A `doctors` record can be linked to at most one user account (unique constraint).
- The audit log must make suspicious linking visible (e.g. a booking followed by a doctor opening the record).

---

## 5. Authentication

### 5.1 Password policy (server-side, frontend mirrors for feedback only)
- **Minimum 12 characters**, maximum **64 characters** (also reject if UTF-8 byte length > 72, because BCrypt ignores bytes beyond 72; never silently truncate).
- Must contain **at least one letter and at least one digit**. **No other composition rules** (no required uppercase/special characters).
- Must not equal or contain the username (case-insensitive).
- Must not appear in a **blocklist of common/breached passwords** (bundle a list file in `src/main/resources/security/common-passwords.txt`, e.g. a top-10k list; compare case-insensitively).
- **No periodic expiry.** Change is required only at first login and after an admin reset.
- Hash with **BCrypt, cost 12** (`BCryptPasswordEncoder(12)`); measure login latency and record it for the paper.

### 5.2 Second factor: TOTP (all roles)
- **Mandatory for every account.** RFC 6238 TOTP: HMAC-SHA1, 6 digits, 30-second step, accept ±1 step of clock drift.
- **Replay protection:** store the last accepted time-step per user and reject a code for the same or an earlier step.
- Secret: 160-bit random (Base32). Store it **encrypted** (AES-GCM) with a key from env var `CLINICA_MFA_KEY`; never log it or return it after enrollment.
- Enrollment shows an `otpauth://totp/Clinica:<username>?secret=…&issuer=Clinica` URI as a QR code (generate the QR in the frontend, e.g. npm `qrcode`) plus the Base32 text for manual entry.
- **Recovery:** if a user loses their phone, the ADMIN performs "Reset MFA". This clears the secret, and the user must re-enroll at next login. Audited. No backup codes.

### 5.3 Login flow
1. `POST /api/auth/login {username, password}`
   - Locked or disabled account, or wrong password → generic `401 "Invalid username or password."` (the same message for every case; never reveal which part failed). Count the failure (§5.4).
   - Correct password → create a session in a **pre-auth state** (no roles) and respond with `nextStep`: `CHANGE_PASSWORD`, `ENROLL_MFA` or `VERIFY_MFA`.
2. **First login / after admin reset:** `CHANGE_PASSWORD` → `POST /api/auth/change-password`, then `ENROLL_MFA` → `GET /api/auth/mfa/setup` + `POST /api/auth/mfa/enable {code}`. **Order: password first, then TOTP.** No other endpoint is reachable until both are done.
3. `POST /api/auth/mfa/verify {code}` → on success: **rotate the session ID**, grant the role authority, reset the failure counter, set `last_login_at`, record `authTime` in the session, and return the user profile with `lastLoginAt` (the previous login) so the UI can show "Last login: …".
4. `GET /api/auth/me` returns `{username, fullName, role, doctorId?, lastLoginAt, sessionExpiresAt, absoluteExpiresAt}`.
5. `POST /api/auth/logout` invalidates the session server-side, clears the cookie, and is audited.

### 5.4 Account lockout
- **5 consecutive failed attempts → account locked for 15 minutes.** Wrong passwords **and** wrong TOTP codes count toward the **same** counter.
- The counter resets on a fully successful login (password + TOTP). The lock lifts automatically after 15 minutes, or earlier through ADMIN "Unlock".
- A locked account gets the same generic 401 as a wrong password.
- Audit every failure, every lock and every unlock.
- **Known limitation (for the paper):** PCI DSS v4 8.3.4 asks for a lockout of at least 30 minutes. The group chose 15 minutes based on CIS Benchmarks (≥15 min) and the OWASP Testing Guide (5–30 min), balancing usability and denial-of-service risk (Liu et al., 2019).

---

## 6. Sessions

- **Server-side Spring Security session** with a cookie: `HttpOnly`, `SameSite=Strict`, `Secure` when served over HTTPS. No JWT. No tokens in `localStorage`.
- **CSRF protection on**, using `CookieCsrfTokenRepository.withHttpOnlyFalse()`. The frontend sends the `X-XSRF-TOKEN` header on POST/PUT/PATCH/DELETE.
- **Development:** use a **Vite dev proxy** (`/api` → `http://localhost:8080`) so the browser sees a single origin. If cross-origin is used instead, CORS must have `allowCredentials(true)` with an exact origin, never `*`.
- **One active session per user** (`maximumSessions(1)`); a new login expires the old session.
- **Idle timeout: 15 minutes, sliding.** Every authenticated request restarts the 15-minute window (`server.servlet.session.timeout=15m`). It is a reset, not an increment.
- **Absolute timeout: 8 hours** from `authTime`, regardless of activity. Implement with a filter that checks the session attribute and invalidates it when exceeded. Audit it as `SESSION_ABSOLUTE_TIMEOUT`.
- **Warning before logout: at 13 minutes idle** (2 minutes before expiry), show a modal with a countdown and a **"Stay signed in"** button (`POST /api/auth/keepalive`). If the user does nothing, the frontend redirects to login with "Your session has expired. Please log in again."
- **Server is the source of truth.** Every authenticated response includes the header `X-Session-Expires-At` (ISO-8601 UTC). The frontend schedules its warning from that header.
- **No background polling.** Do not add timers that call the API, because they would keep the session alive forever. The countdown is computed locally from the last response header.
- **Multiple tabs:** sync the last-activity timestamp, the warning and the logout across tabs with `BroadcastChannel('clinica-session')`.
- 401 anywhere → clear client state and go to login. 403 → show "You do not have permission to do this." and display no data.
- Send `Cache-Control: no-store` on authenticated API responses.

---

## 7. Audit logging

### 7.1 Principle
**All security-relevant actions are recorded, including reads of patient data.** If the audit record cannot be written, the action **fails** (fail-closed): the audit insert runs in the same transaction as the action and a failure rolls it back. For reads, return 500 and no data.

### 7.2 Event catalog (`action` values)
| Category | Events |
| --- | --- |
| Authentication | `AUTH_LOGIN_PASSWORD_OK`, `AUTH_LOGIN_FAILED`, `AUTH_MFA_OK`, `AUTH_MFA_FAILED`, `AUTH_LOGOUT`, `SESSION_IDLE_TIMEOUT`, `SESSION_ABSOLUTE_TIMEOUT`, `ACCOUNT_LOCKED`, `ACCOUNT_UNLOCKED`, `PASSWORD_CHANGED`, `MFA_ENROLLED` |
| Access denials | `ACCESS_DENIED` (403, with method + path), `UNAUTHENTICATED_REQUEST` (401 on a protected endpoint) |
| Admin actions | `USER_CREATED`, `USER_UPDATED`, `USER_DISABLED`, `USER_ENABLED`, `ROLE_CHANGED`, `DOCTOR_LINK_CHANGED`, `PASSWORD_RESET_BY_ADMIN`, `MFA_RESET_BY_ADMIN`, `AUDIT_LOG_VIEWED`, `AUDIT_CHAIN_VERIFIED` |
| Patient reads | `PATIENT_LIST_VIEWED` (**one event per list request**, details include result count and filters), `PATIENT_RECORD_VIEWED` (details include whether history was returned) |
| Patient changes | `PATIENT_CREATED`, `PATIENT_UPDATED`, `PATIENT_ARCHIVED`, `PATIENT_RESTORED`, `MEDICAL_HISTORY_APPENDED`, `MEDICAL_BACKGROUND_SET` |
| Doctors | `DOCTOR_LIST_VIEWED`, `DOCTOR_CREATED`, `DOCTOR_UPDATED`, `DOCTOR_SCHEDULE_CHANGED`, `DOCTOR_DELETED` |
| Appointments | `AVAILABILITY_VIEWED`, `APPOINTMENT_LIST_VIEWED`, `APPOINTMENT_BOOKED`, `APPOINTMENT_COMPLETED`, `APPOINTMENT_CANCELLED` |
| Payments | `PAYMENT_LIST_VIEWED`, `PAYMENT_RECORDED` |

### 7.3 Record fields
`id`, `occurred_at` (UTC, ms), `actor_user_id` (nullable for anonymous), `actor_username`, `actor_role`, `action`, `target_type`, `target_id`, `outcome` (`SUCCESS` | `FAILURE` | `DENIED`), `details` (JSON, small), `ip_address`, `session_ref` (SHA-256 of the session ID, never the raw ID), `prev_hash`, `row_hash`.

### 7.4 Never log
Passwords (even wrong ones), TOTP codes or secrets, raw session IDs, CSRF tokens, PayMongo keys, **medical history text, ailment text or other clinical content**. For updates, log **which fields changed** (e.g. `{"fields":["contact","insuranceProvider"]}`), not their values.

### 7.5 Integrity (all four controls)
1. **No edit/delete in the app:** no endpoint, service or repository method updates or deletes audit rows (repository exposes save + read queries only).
2. **DB triggers:** `BEFORE UPDATE` and `BEFORE DELETE` triggers on `audit_log` that `SIGNAL SQLSTATE '45000'`. Write each trigger as a single statement (no `BEGIN…END`) so Spring's script runner can execute it; use `DROP TRIGGER IF EXISTS` first so it stays idempotent.
3. **Hash chain:** `row_hash = SHA-256(prev_hash || canonical(occurred_at, actor_user_id, actor_username, actor_role, action, target_type, target_id, outcome, details, ip_address, session_ref))`. The first row uses 64 zeros as `prev_hash`. Appends must be serialized (e.g. lock a single-row `audit_chain_head` table `FOR UPDATE` inside the transaction). `GET /api/admin/audit-logs/verify` recomputes the chain and reports the first broken row.
4. **Separate DB accounts:** the runtime datasource user (`clinica_app`) has `SELECT, INSERT, UPDATE, DELETE` on application tables but **only `SELECT, INSERT` on `audit_log` and `UPDATE` on `audit_chain_head`**. Schema initialization runs as a different owner user through `spring.sql.init.username` / `spring.sql.init.password` (`clinica_owner`, DDL rights). Create both users with a Docker init script (`docker/mysql-init/*.sql`, mounted at `/docker-entrypoint-initdb.d`). Credentials come from `.env` only. This keeps audit and business writes in one transaction (needed for fail-closed) while preventing the app account from altering logs.
- Limitation to state in the paper: a MySQL root/owner user can still bypass these controls; the hash chain makes such tampering **detectable**, not impossible.

### 7.6 Retention
Keep all audit records; no deletion in the prototype. A formal retention policy is future work (NPC Circular 2023-06 asks that security logs be kept longer than general logs, with backup).

### 7.7 Timestamps
- Generated on the **server** only (`Instant.now()`), stored in UTC as `DATETIME(3)`, with `spring.jpa.properties.hibernate.jdbc.time_zone=UTC`.
- Displayed in the UI in `Asia/Manila`.
- Assume an NTP-synchronized server clock (state this in the paper).

---

## 8. API changes

### 8.1 New endpoints
| Method | Path | Who |
| --- | --- | --- |
| POST | `/api/auth/login` | public |
| POST | `/api/auth/mfa/verify` | pre-auth session |
| POST | `/api/auth/change-password` | pre-auth (first login) or any authenticated user |
| GET | `/api/auth/mfa/setup` | pre-auth (enrollment step) |
| POST | `/api/auth/mfa/enable` | pre-auth (enrollment step) |
| GET | `/api/auth/me` | authenticated |
| POST | `/api/auth/keepalive` | authenticated |
| POST | `/api/auth/logout` | authenticated |
| GET | `/api/auth/csrf` | public (issues the CSRF cookie) |
| GET/POST | `/api/admin/users` | ADMIN |
| PUT | `/api/admin/users/{id}` | ADMIN (name, role, doctor link) |
| POST | `/api/admin/users/{id}/disable`, `/enable`, `/unlock`, `/reset-password`, `/reset-mfa` | ADMIN, not self |
| GET | `/api/admin/doctor-options` | ADMIN (`id`, `name` only) |
| GET | `/api/admin/audit-logs?from&to&actor&action&page&size` | ADMIN |
| GET | `/api/admin/audit-logs/verify` | ADMIN |
| PATCH | `/api/patients/{id}/archive`, `/restore` | RECEPTIONIST |
| PUT | `/api/patients/{id}/medical-background` | DOCTOR, linked patients only. Body `{background}` (at most 2000 characters; blank clears it). Audited as `MEDICAL_BACKGROUND_SET` without the text |

`reset-password` generates a random temporary password, returns it **once** in the response for the admin to hand over privately, sets `must_change_password=true`, and is audited (the password itself is not logged).

### 8.2 Changed endpoints
| Endpoint | Change |
| --- | --- |
| `GET /api/patients`, `GET /api/patients/{id}` | Role-filtered: RECEPTIONIST gets no `medicalHistory`; DOCTOR gets linked patients only, with history; archived patients excluded unless `?archived=true` (RECEPTIONIST). |
| `POST/PUT /api/patients` | RECEPTIONIST only; `medicalBackground` rejected (400) for RECEPTIONIST (pending Open decision D2). |
| `POST /api/patients/{id}/history` | DOCTOR, linked only; add `@Valid` DTO with `@NotBlank` and `@Size(max = 2000)` (replace the raw `Map`). |
| `DELETE /api/patients/{id}` | **Removed** (replaced by archive). |
| `POST /api/appointments`, `PATCH /api/appointments/{id}/complete` | Never write to the patient's medical history. The visit reason stays on the appointment (and updates the patient's current ailment); doctors read it there. |
| `GET /api/appointments` | DOCTOR gets own only. |
| `PATCH /api/appointments/{id}/complete` | RECEPTIONIST any; DOCTOR own only. Also reject completing an appointment that is already `PAID`. |
| Doctor DTOs and entity | `salary` removed everywhere. |

### 8.3 Error responses
- 401: `{"status":401,"message":"Authentication required."}` (login failure: `"Invalid username or password."`)
- 403: `{"status":403,"message":"You do not have permission to perform this action."}`
- Implement with a custom `AuthenticationEntryPoint` and `AccessDeniedHandler`; both also write audit events.

---

## 9. Database changes (`schema.sql`, idempotent)

### 9.1 `users`
`id BIGINT PK`, `username VARCHAR(50) UNIQUE NOT NULL`, `full_name VARCHAR(100) NOT NULL`, `password_hash CHAR(60) NOT NULL`, `role VARCHAR(20) NOT NULL CHECK (role IN ('ADMIN','RECEPTIONIST','DOCTOR'))`, `doctor_id BIGINT NULL UNIQUE FK → doctors(id) ON DELETE SET NULL`, `enabled BOOLEAN NOT NULL DEFAULT TRUE`, `must_change_password BOOLEAN NOT NULL DEFAULT TRUE`, `mfa_secret_enc VARBINARY(256) NULL`, `mfa_enabled BOOLEAN NOT NULL DEFAULT FALSE`, `mfa_last_step BIGINT NULL`, `failed_attempts INT NOT NULL DEFAULT 0`, `locked_until DATETIME(3) NULL`, `last_login_at DATETIME(3) NULL`, `created_at DATETIME(3) NOT NULL`, `updated_at DATETIME(3) NOT NULL`.
Add a CHECK constraint: `role = 'DOCTOR'` requires `doctor_id` (or enforce in service if a CHECK is awkward with `SET NULL`; a DOCTOR with a null link is denied access per §4.2). When a doctor record is deleted, disable the linked account.

### 9.2 `audit_log` and `audit_chain_head`
Columns as in §7.3, `details JSON`, `prev_hash CHAR(64)`, `row_hash CHAR(64)`; indexes on `occurred_at`, `actor_user_id`, `action`, `(target_type, target_id)`. `audit_chain_head(id TINYINT PK = 1, last_hash CHAR(64))`. Triggers per §7.5.

### 9.3 `patients`
Add `archived BOOLEAN NOT NULL DEFAULT FALSE`, `archived_at DATETIME(3) NULL`, `archived_by BIGINT NULL`.

### 9.4 `doctors`
**Drop `salary`** (migration guarded by an `information_schema` check). Remove it from the `Doctor` entity, `DoctorRequest`, `DoctorResponse`, validation and the React Doctor Directory. Rationale: data minimization; a scheduling system does not need payroll data.

### 9.5 Initial admin
On startup, if no ADMIN exists, create one from env vars `CLINICA_ADMIN_USERNAME` and `CLINICA_ADMIN_INITIAL_PASSWORD` (fail startup if the password is missing or does not meet the policy). `must_change_password=true` and MFA enrollment are required at first login. **Never commit a default credential.**

---

## 10. Frontend changes

- `client.js`: `credentials: 'include'`, send `X-XSRF-TOKEN` (read from the `XSRF-TOKEN` cookie) on state-changing requests, read `X-Session-Expires-At` after every response, and handle 401/403 globally.
- `AuthContext` (calls `/api/auth/me` on load) and a `ProtectedRoute` wrapper. Screens and menu items are filtered by role (UX only; the server enforces).
- New screens: **Login**, **Verify code (TOTP)**, **Change password** (live policy feedback), **Set up authenticator** (QR + manual key + confirm code), **Session warning modal** (countdown + "Stay signed in"), **Admin → Users**, **Admin → Audit log** (filters, pagination, "Verify chain"), **Admin dashboard**.
- NavBar: user's name, role, "Last login: <Asia/Manila time>", Log out.
- Remove the salary column/inputs; remove the patient Delete button (replace with Archive/Restore for RECEPTIONIST); hide the medical history panel unless the role is DOCTOR.
- Hide the PayMongo checkout button (integration disabled).
- After logout or 401: clear all in-memory state and `BroadcastChannel`-notify other tabs. The existing `localStorage` key for doctor on-duty overrides holds no patient data and may stay.

---

## 11. PayMongo

The integration stays **disabled**. Webhook signature verification is out of scope.
- Add `clinica.paymongo.enabled=false` (default false) and put `@ConditionalOnProperty` on `PayMongoCheckoutController`, `PayMongoPaymentService`, `PayMongoRestClient` and `PayMongoConfig` so the endpoints are not registered. Deny-by-default then blocks the paths.
- Do not modify the PayMongo code otherwise.

---

## 12. Testing and evidence (needed for the IEEE paper)

Use JUnit 5 + Spring Boot Test + MockMvc + `spring-security-test`. Run the integration tests against the Docker MySQL; triggers and CHECK constraints are MySQL-specific, so do not use H2. Record the commit, environment, input, expected result, actual result, tester and date for each test.

**Required tests**
1. **Access matrix:** for **every endpoint × every role + anonymous**, assert the expected 2xx/401/403 according to §4. Generate the list from the controller mappings so no endpoint is missed. Report the pass rate.
2. **Field filtering:** RECEPTIONIST list and detail responses never contain `medicalHistory`; no response anywhere contains `salary`.
3. **Doctor link:** a doctor can read a linked patient, gets 403 for an unlinked one, can complete only own appointments, and is denied entirely with a missing link.
4. **Authentication:** generic error for wrong user, wrong password and locked account; first-login flow cannot be bypassed by calling other endpoints directly; TOTP drift ±1 accepted, ±2 rejected, replayed code rejected.
5. **Password policy:** rejects length 11, 65+ characters, >72 bytes, no digit, no letter, contains the username, blocklisted; accepts a valid passphrase.
6. **Lockout:** the 5th consecutive failure (password or TOTP, mixed) locks the account; still locked at 14:59; unlocked at 15:00; admin unlock works; success resets the counter.
7. **Sessions:** session ID changes after login; old session is rejected after logout; idle expiry at 15 min; activity extends it; absolute expiry at 8 h even with activity; `X-Session-Expires-At` present; CSRF missing → 403.
8. **Audit completeness:** for each action in §7.2, exactly one audit row with the correct actor, action, target and outcome. Report completeness %.
9. **Audit integrity:** an UPDATE/DELETE on `audit_log` as `clinica_app` fails (grant and trigger); a row tampered by the owner user is detected by `/verify`; if the audit insert fails, the business change is rolled back.
10. **No secrets in logs:** grep the application and audit logs after a test run for passwords, TOTP codes, session IDs and history text.

**Measurements to report:** matrix pass rate, audit completeness %, BCrypt login latency (median and p95), overhead of audit writes per request.

---

## 13. Open decisions (do not implement until confirmed)

- **D1 — Cancelling COMPLETED/PAID appointments.** Currently cancellation hard-deletes the appointment and cascades to its payment, destroying a financial record. The receptionist is allowed to cancel any status. Proposed alternative: a `CANCELLED` status (soft cancel) that keeps the payment. Until decided, keep the existing behavior and make sure `APPOINTMENT_CANCELLED` records the appointment ID, prior status and whether a payment existed.
- **D2 — Medical background at registration.** Under the current spec the receptionist cannot write `medicalBackground`. Confirm whether intake staff should be able to enter it without being able to read it later.
- **D3 — Meaning of the panel's "second notification".** The group's understanding is "second login factor" (implemented as TOTP). Confirm with the panel.

---

## 14. Rationale and references (for the paper)

| Decision | Basis |
| --- | --- |
| Health data handled as *sensitive personal information* (not "PHI", a US/HIPAA term) | RA 10173 and its IRR; NPC Circular 2023-06 (security of personal data, government and private sector; repeals Circular 16-01) |
| Role-based, need-to-know access; admin without clinical access (separation of duties) | HIPAA minimum-necessary rule (45 CFR 164.502(b), 164.514(d)) as a reference framework; least privilege |
| Admin = clinic manager/owner; DPO/owner reviews logs | RA 10173 accountability principle; NPC requirement to designate a DPO |
| MFA for all accounts | NPC Circular 2023-06 (MFA or secure encrypted links for online access to sensitive data) |
| 12-character minimum, letters + digits, blocklist, no other composition rules | PCI DSS v4 8.3.6; NIST SP 800-63B-4 (forbids composition rules); Komanduri et al., CHI 2011; Shay et al., ACM TISSEC 2016 |
| BCrypt cost 12, 72-byte limit handled | OWASP Password Storage / Authentication cheat sheets |
| Lockout 5 attempts / 15 min | CIS Benchmarks (≤5 attempts, ≥15 min); OWASP WSTG (5–30 min); NIST 800-63B-4 (≤100 consecutive failures); DoS trade-off: Liu et al., SecureComm 2019. Gap vs PCI DSS 8.3.4 (≥30 min) acknowledged |
| Idle timeout 15 min (sliding) | PCI DSS v4 8.2.8; NIST 800-63B-4 (AAL3 ≤15 min; AAL2 ≤1 h, so stricter than required for password + TOTP); OWASP Session Management Cheat Sheet (2–5 min high-value, 15–30 low-risk); HIPAA 164.312(a)(2)(iii) sets no number. No Philippine rule sets a value |
| Absolute timeout 8 h | OWASP (4–8 h workday example); NIST 800-63B-4 (≤24 h AAL2, ≤12 h AAL3) |
| Warning 2 min before logout with extend | WCAG 2.2.1 Timing Adjustable (≥20 s to extend); 2 min is a usability choice |
| Server-side session + CSRF; timeout enforced on the server | OWASP Session Management Cheat Sheet; OWASP WSTG |
| Log all security events including reads; never log secrets/clinical text; protect log integrity | HIPAA 164.312(b) audit controls (reference); OWASP Logging Cheat Sheet; OWASP Proactive Controls C9; NPC Circular 2023-06 log retention |
| Outpatient only; break-glass as future work | Ferreira et al. (2006); Farinha et al. (2010) |

Source links:
- NPC Circular 2023-06 FAQ: https://privacy.gov.ph/wp-content/uploads/2024/12/v12-19-2024_FAQ-NPC-Circular-2023-06_NNJ_JDN.pdf
- NIST SP 800-63B-4 (passwords, session): https://pages.nist.gov/800-63-4/sp800-63b/authenticators · https://pages.nist.gov/800-63-4/sp800-63b/session
- PCI SSC FAQ on 8.2.8: https://www.pcisecuritystandards.org/faqs/1147/
- OWASP Session Management: https://cheatsheetseries.owasp.org/cheatsheets/Session_Management_Cheat_Sheet.html
- OWASP Logging: https://cheatsheetseries.owasp.org/cheatsheets/Logging_Cheat_Sheet.html
- OWASP Authentication: https://cheatsheetseries.owasp.org/cheatsheets/Authentication_Cheat_Sheet.html
- OWASP WSTG lockout testing: https://owasp.org/www-project-web-security-testing-guide/latest/4-Web_Application_Security_Testing/04-Authentication_Testing/03-Testing_for_Weak_Lock_Out_Mechanism
- WCAG 2.2.1: https://www.w3.org/WAI/WCAG22/Understanding/timing-adjustable.html
- HIPAA 45 CFR 164.312: https://www.law.cornell.edu/cfr/text/45/164.312
- Komanduri et al., CHI 2011: https://www.pdl.cmu.edu/ftp/Storage/mazurek-chi11.pdf
- Shay et al., TISSEC 2016: https://users.ece.cmu.edu/~lbauer/papers/2016/tissec2016-password-policies.pdf
- Liu et al., SecureComm 2019: https://web.cs.wpi.edu/~yliu25/publications/securecomm2019.pdf
- Ferreira et al.: https://www.cs.kent.ac.uk/pubs/2006/2415/content.pdf
- Farinha et al.: https://scitepress.org/Papers/2010/27482/pdf/index.html

---

## 15. Suggested implementation order

1. **Foundation:** DB users + init script, `schema.sql` additions (users, audit tables, triggers, patient archive, drop salary), disable PayMongo, add `spring-boot-starter-security`.
2. **Audit service** (hash chain, fail-closed) — before anything else uses it.
3. **Authentication:** password policy, BCrypt, login → change password → TOTP enroll/verify, lockout, initial admin.
4. **Sessions:** cookie settings, CSRF, idle + absolute timeouts, expiry header, 401/403 handlers.
5. **Authorization:** URL rules, `@PreAuthorize`, doctor-link checks, role-specific DTOs, endpoint changes in §8.2.
6. **Admin endpoints** (users, resets, unlock, audit viewer, chain verify).
7. **Frontend** (auth screens, client changes, session modal + tab sync, role-aware UI, admin screens).
8. **Tests and measurements** (§12), then documentation.

## 16. Guardrails for Claude Code

- Never commit secrets or default credentials; all secrets come from `.env` (already git-ignored).
- Never weaken, skip or delete a security test to make it pass; fix the code or ask.
- Never log passwords, codes, secrets, session IDs or clinical text.
- Never trust client-supplied IDs for ownership; derive identity from the `SecurityContext`.
- Keep the existing `ApiError` response shape and the existing validation and business rules unless this spec changes them.
- Keep `schema.sql` idempotent; it runs on every startup.
- Use fictitious data only.
- Small, reviewable commits per step in §15. Ask before touching anything listed as out of scope or as an open decision.
