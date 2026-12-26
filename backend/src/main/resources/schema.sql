-- Mirrors docs/DATA_MODEL.md. Keep both in sync.

CREATE TABLE IF NOT EXISTS doctors (
    id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
    name               VARCHAR(100) NOT NULL,
    age                INT NOT NULL CHECK (age BETWEEN 0 AND 150),
    contact            VARCHAR(30) NOT NULL
);

CREATE TABLE IF NOT EXISTS doctor_schedules (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    doctor_id    BIGINT NOT NULL,
    day_of_week  VARCHAR(9) NOT NULL,
    start_time   TIME NOT NULL,
    end_time     TIME NOT NULL,
    FOREIGN KEY (doctor_id) REFERENCES doctors(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS patients (
    id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
    name               VARCHAR(100) NOT NULL,
    age                INT NOT NULL CHECK (age BETWEEN 0 AND 150),
    contact            VARCHAR(30) NOT NULL,
    ailment            VARCHAR(255) NOT NULL,
    insurance_provider VARCHAR(100) NULL,
    archived           BOOLEAN NOT NULL DEFAULT FALSE,
    archived_at        DATETIME(3) NULL,
    archived_by        BIGINT NULL
);

CREATE TABLE IF NOT EXISTS patient_medical_history (
    patient_id  BIGINT NOT NULL,
    entry_order INT NOT NULL,
    entry       TEXT NOT NULL,
    PRIMARY KEY (patient_id, entry_order),
    FOREIGN KEY (patient_id) REFERENCES patients(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS appointments (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    patient_id        BIGINT NOT NULL,
    doctor_id         BIGINT NOT NULL,
    appointment_date  DATE NOT NULL,
    start_time        TIME NOT NULL,
    status            VARCHAR(20) NOT NULL DEFAULT 'SCHEDULED',
    payment_method    VARCHAR(20) NULL,
    ailment           VARCHAR(255) NULL,
    FOREIGN KEY (patient_id) REFERENCES patients(id) ON DELETE CASCADE,
    FOREIGN KEY (doctor_id) REFERENCES doctors(id),
    UNIQUE (doctor_id, appointment_date, start_time),
    UNIQUE (patient_id, appointment_date, start_time)
);

CREATE TABLE IF NOT EXISTS payments (
    id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
    appointment_id     BIGINT NOT NULL UNIQUE,
    amount             DECIMAL(10,2) NOT NULL CHECK (amount >= 0),
    method             VARCHAR(20) NOT NULL,
    status             VARCHAR(10) NOT NULL DEFAULT 'UNPAID',
    paid_at            DATETIME NULL,
    received_by        VARCHAR(100) NULL,     -- CASH: staff who received the cash
    card_last4         CHAR(4) NULL,          -- CARD: last 4 digits only, never the full card number
    approval_code      VARCHAR(100) NULL,     -- CARD: approval code from POS terminal; INSURANCE: claim/LOA reference
    gcash_reference    CHAR(13) NULL,         -- GCASH: 13-digit GCash reference number
    installment_months TINYINT NULL,          -- CARD >= 10,000.00 only: 3, 6 or 12; NULL = straight payment
    gateway_name       VARCHAR(30) NULL,      -- Online gateway identifier, e.g. 'PAYMONGO_SANDBOX'; NULL = manual
    gateway_reference  VARCHAR(100) NULL,     -- PayMongo pay_xxx / cs_xxx reference ID
    FOREIGN KEY (appointment_id) REFERENCES appointments(id) ON DELETE CASCADE,
    CONSTRAINT chk_payments_method CHECK (method IN ('CASH', 'CARD', 'GCASH', 'INSURANCE')),
    CONSTRAINT chk_payments_status CHECK (status IN ('UNPAID', 'PAID')),
    CONSTRAINT chk_payments_paid_at CHECK ((status = 'PAID' AND paid_at IS NOT NULL) OR (status = 'UNPAID' AND paid_at IS NULL)),
    CONSTRAINT chk_payments_method_details CHECK (
        -- Manual cash payment
        (method = 'CASH' AND gateway_name IS NULL
            AND received_by IS NOT NULL AND TRIM(received_by) <> ''
            AND card_last4 IS NULL AND approval_code IS NULL AND gcash_reference IS NULL)
     OR -- Manual card payment (POS terminal)
        (method = 'CARD' AND gateway_name IS NULL
            AND card_last4 IS NOT NULL AND card_last4 REGEXP '^[0-9]{4}$'
            AND approval_code IS NOT NULL AND approval_code REGEXP '^[A-Za-z0-9]{1,12}$'
            AND received_by IS NULL AND gcash_reference IS NULL)
     OR -- Online card payment via gateway (approval_code holds gateway payment ID, longer format)
        (method = 'CARD' AND gateway_name IS NOT NULL
            AND card_last4 IS NOT NULL AND card_last4 REGEXP '^[0-9]{4}$'
            AND approval_code IS NOT NULL
            AND received_by IS NULL AND gcash_reference IS NULL)
     OR -- Manual GCash payment (13-digit reference from GCash app)
        (method = 'GCASH' AND gateway_name IS NULL
            AND gcash_reference IS NOT NULL AND gcash_reference REGEXP '^[0-9]{13}$'
            AND received_by IS NULL AND card_last4 IS NULL AND approval_code IS NULL)
     OR -- Online GCash payment via gateway (gcash_reference holds gateway payment ID)
        (method = 'GCASH' AND gateway_name IS NOT NULL
            AND gcash_reference IS NOT NULL
            AND received_by IS NULL AND card_last4 IS NULL AND approval_code IS NULL)
     OR -- Insurance payment
        (method = 'INSURANCE'
            AND approval_code IS NOT NULL AND TRIM(approval_code) <> ''
            AND card_last4 IS NULL AND gcash_reference IS NULL)
    ),
    CONSTRAINT chk_payments_installment CHECK (
        installment_months IS NULL
        OR (installment_months IN (3, 6, 12) AND method = 'CARD' AND amount >= 10000.00)
    )
);

-- Upgrades for databases created before the columns/constraints above existed.
-- CREATE TABLE IF NOT EXISTS doesn't alter an existing table, and MySQL has no
-- ADD COLUMN / ADD CONSTRAINT IF NOT EXISTS, so each change checks
-- information_schema first and runs only when missing. Safe on every startup.
-- Keep each definition identical to the CREATE TABLE above.

-- Safely drop specialization_id FK and column from doctors if present in existing databases
SET @fk = (SELECT CONSTRAINT_NAME FROM information_schema.KEY_COLUMN_USAGE
           WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'doctors' AND COLUMN_NAME = 'specialization_id' LIMIT 1);
SET @drop_fk = IF(@fk IS NOT NULL, CONCAT('ALTER TABLE doctors DROP FOREIGN KEY ', @fk), 'SELECT 1');
PREPARE stmt FROM @drop_fk;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @drop_col = IF((SELECT COUNT(*) FROM information_schema.COLUMNS
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'doctors' AND COLUMN_NAME = 'specialization_id') > 0,
                   'ALTER TABLE doctors DROP COLUMN specialization_id',
                   'SELECT 1');
PREPARE stmt FROM @drop_col;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @drop_table = IF((SELECT COUNT(*) FROM information_schema.TABLES
                      WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'specializations') > 0,
                     'DROP TABLE specializations',
                     'SELECT 1');
PREPARE stmt FROM @drop_table;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS
               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'payments' AND COLUMN_NAME = 'received_by') = 0,
              'ALTER TABLE payments ADD COLUMN received_by VARCHAR(100) NULL AFTER paid_at',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS
               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'payments' AND COLUMN_NAME = 'card_last4') = 0,
              'ALTER TABLE payments ADD COLUMN card_last4 CHAR(4) NULL AFTER received_by',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS
               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'payments' AND COLUMN_NAME = 'approval_code') = 0,
              'ALTER TABLE payments ADD COLUMN approval_code VARCHAR(12) NULL AFTER card_last4',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS
               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'payments' AND COLUMN_NAME = 'gcash_reference') = 0,
              'ALTER TABLE payments ADD COLUMN gcash_reference CHAR(13) NULL AFTER approval_code',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS
               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'payments' AND COLUMN_NAME = 'installment_months') = 0,
              'ALTER TABLE payments ADD COLUMN installment_months TINYINT NULL AFTER gcash_reference',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
               WHERE CONSTRAINT_SCHEMA = DATABASE() AND TABLE_NAME = 'payments' AND CONSTRAINT_NAME = 'chk_payments_method') = 0,
              'ALTER TABLE payments ADD CONSTRAINT chk_payments_method CHECK (method IN (''CASH'', ''CARD'', ''GCASH'', ''INSURANCE''))',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
               WHERE CONSTRAINT_SCHEMA = DATABASE() AND TABLE_NAME = 'payments' AND CONSTRAINT_NAME = 'chk_payments_status') = 0,
              'ALTER TABLE payments ADD CONSTRAINT chk_payments_status CHECK (status IN (''UNPAID'', ''PAID''))',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
               WHERE CONSTRAINT_SCHEMA = DATABASE() AND TABLE_NAME = 'payments' AND CONSTRAINT_NAME = 'chk_payments_paid_at') = 0,
              'ALTER TABLE payments ADD CONSTRAINT chk_payments_paid_at CHECK ((status = ''PAID'' AND paid_at IS NOT NULL) OR (status = ''UNPAID'' AND paid_at IS NULL))',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
               WHERE CONSTRAINT_SCHEMA = DATABASE() AND TABLE_NAME = 'payments' AND CONSTRAINT_NAME = 'chk_payments_method_details') = 0,
              'ALTER TABLE payments ADD CONSTRAINT chk_payments_method_details CHECK ((method = ''CASH'' AND received_by IS NOT NULL AND TRIM(received_by) <> '''' AND card_last4 IS NULL AND approval_code IS NULL AND gcash_reference IS NULL) OR (method = ''CARD'' AND card_last4 IS NOT NULL AND card_last4 REGEXP ''^[0-9]{4}$'' AND approval_code IS NOT NULL AND approval_code REGEXP ''^[A-Za-z0-9]{1,12}$'' AND received_by IS NULL AND gcash_reference IS NULL) OR (method = ''GCASH'' AND gcash_reference IS NOT NULL AND gcash_reference REGEXP ''^[0-9]{13}$'' AND received_by IS NULL AND card_last4 IS NULL AND approval_code IS NULL) OR (method = ''INSURANCE'' AND approval_code IS NOT NULL AND TRIM(approval_code) <> '''' AND card_last4 IS NULL AND gcash_reference IS NULL))',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
               WHERE CONSTRAINT_SCHEMA = DATABASE() AND TABLE_NAME = 'payments' AND CONSTRAINT_NAME = 'chk_payments_installment') = 0,
              'ALTER TABLE payments ADD CONSTRAINT chk_payments_installment CHECK (installment_months IS NULL OR (installment_months IN (3, 6, 12) AND method = ''CARD'' AND amount >= 10000.00))',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- === New column migrations (safe on every startup) ===

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS
               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'appointments' AND COLUMN_NAME = 'status') = 0,
              'ALTER TABLE appointments ADD COLUMN status VARCHAR(20) NOT NULL DEFAULT ''SCHEDULED''',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS
               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'appointments' AND COLUMN_NAME = 'payment_method') = 0,
              'ALTER TABLE appointments ADD COLUMN payment_method VARCHAR(20) NULL',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS
               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'patients' AND COLUMN_NAME = 'insurance_provider') = 0,
              'ALTER TABLE patients ADD COLUMN insurance_provider VARCHAR(100) NULL',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS
               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'appointments' AND COLUMN_NAME = 'ailment') = 0,
              'ALTER TABLE appointments ADD COLUMN ailment VARCHAR(255) NULL',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- Widen approval_code to 100 chars to accommodate insurance claim/LOA references
SET @ddl = IF((SELECT CHARACTER_MAXIMUM_LENGTH FROM information_schema.COLUMNS
               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'payments' AND COLUMN_NAME = 'approval_code') < 100,
              'ALTER TABLE payments MODIFY COLUMN approval_code VARCHAR(100) NULL',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- Drop and recreate chk_payments_method to include INSURANCE (existing DBs have the old 3-value constraint)
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
               WHERE CONSTRAINT_SCHEMA = DATABASE() AND TABLE_NAME = 'payments' AND CONSTRAINT_NAME = 'chk_payments_method') > 0,
              'ALTER TABLE payments DROP CONSTRAINT chk_payments_method',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
               WHERE CONSTRAINT_SCHEMA = DATABASE() AND TABLE_NAME = 'payments' AND CONSTRAINT_NAME = 'chk_payments_method') = 0,
              'ALTER TABLE payments ADD CONSTRAINT chk_payments_method CHECK (method IN (''CASH'', ''CARD'', ''GCASH'', ''INSURANCE''))',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- Drop and recreate chk_payments_method_details to include INSURANCE branch
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
               WHERE CONSTRAINT_SCHEMA = DATABASE() AND TABLE_NAME = 'payments' AND CONSTRAINT_NAME = 'chk_payments_method_details') > 0,
              'ALTER TABLE payments DROP CONSTRAINT chk_payments_method_details',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- Old chk_payments_method_details replaced by gateway-aware version below (see PayMongo migration)
SET @ddl = 'SELECT 1';
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- === PayMongo Gateway columns (safe on every startup) ===

-- Add gateway_name column if missing
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS
               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'payments' AND COLUMN_NAME = 'gateway_name') = 0,
              'ALTER TABLE payments ADD COLUMN gateway_name VARCHAR(30) NULL AFTER installment_months',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- Add gateway_reference column if missing
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS
               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'payments' AND COLUMN_NAME = 'gateway_reference') = 0,
              'ALTER TABLE payments ADD COLUMN gateway_reference VARCHAR(100) NULL AFTER gateway_name',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- Drop old chk_payments_method_details (does not include gateway-aware branches)
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
               WHERE CONSTRAINT_SCHEMA = DATABASE() AND TABLE_NAME = 'payments' AND CONSTRAINT_NAME = 'chk_payments_method_details') > 0,
              'ALTER TABLE payments DROP CONSTRAINT chk_payments_method_details',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- Recreate chk_payments_method_details with gateway-aware branches
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
               WHERE CONSTRAINT_SCHEMA = DATABASE() AND TABLE_NAME = 'payments' AND CONSTRAINT_NAME = 'chk_payments_method_details') = 0,
              'ALTER TABLE payments ADD CONSTRAINT chk_payments_method_details CHECK ((method = ''CASH'' AND gateway_name IS NULL AND received_by IS NOT NULL AND TRIM(received_by) <> '''' AND card_last4 IS NULL AND approval_code IS NULL AND gcash_reference IS NULL) OR (method = ''CARD'' AND gateway_name IS NULL AND card_last4 IS NOT NULL AND card_last4 REGEXP ''^[0-9]{4}$'' AND approval_code IS NOT NULL AND approval_code REGEXP ''^[A-Za-z0-9]{1,12}$'' AND received_by IS NULL AND gcash_reference IS NULL) OR (method = ''CARD'' AND gateway_name IS NOT NULL AND card_last4 IS NOT NULL AND card_last4 REGEXP ''^[0-9]{4}$'' AND approval_code IS NOT NULL AND received_by IS NULL AND gcash_reference IS NULL) OR (method = ''GCASH'' AND gateway_name IS NULL AND gcash_reference IS NOT NULL AND gcash_reference REGEXP ''^[0-9]{13}$'' AND received_by IS NULL AND card_last4 IS NULL AND approval_code IS NULL) OR (method = ''GCASH'' AND gateway_name IS NOT NULL AND gcash_reference IS NOT NULL AND received_by IS NULL AND card_last4 IS NULL AND approval_code IS NULL) OR (method = ''INSURANCE'' AND approval_code IS NOT NULL AND TRIM(approval_code) <> '''' AND card_last4 IS NULL AND gcash_reference IS NULL))',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- Widen gcash_reference from CHAR(13) to VARCHAR(100) to accommodate gateway payment IDs
SET @ddl = IF((SELECT CHARACTER_MAXIMUM_LENGTH FROM information_schema.COLUMNS
               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'payments' AND COLUMN_NAME = 'gcash_reference') < 100,
              'ALTER TABLE payments MODIFY COLUMN gcash_reference VARCHAR(100) NULL',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ---------------------------------------------------------------------------
-- Authentication and audit (docs/SECURITY_SPEC.md 9.1, 9.2). New tables only,
-- so CREATE TABLE IF NOT EXISTS is enough.
-- ---------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS users (
    id                   BIGINT AUTO_INCREMENT PRIMARY KEY,
    username             VARCHAR(50) NOT NULL UNIQUE,
    full_name            VARCHAR(100) NOT NULL,
    password_hash        CHAR(60) NOT NULL,
    role                 VARCHAR(20) NOT NULL,
    doctor_id            BIGINT NULL UNIQUE,
    enabled              BOOLEAN NOT NULL DEFAULT TRUE,
    must_change_password BOOLEAN NOT NULL DEFAULT TRUE,
    mfa_secret_enc       VARBINARY(256) NULL,
    mfa_enabled          BOOLEAN NOT NULL DEFAULT FALSE,
    mfa_last_step        BIGINT NULL,
    failed_attempts      INT NOT NULL DEFAULT 0,
    locked_until         DATETIME(3) NULL,
    last_login_at        DATETIME(3) NULL,
    created_at           DATETIME(3) NOT NULL,
    updated_at           DATETIME(3) NOT NULL,
    FOREIGN KEY (doctor_id) REFERENCES doctors(id) ON DELETE SET NULL,
    CONSTRAINT chk_users_role CHECK (role IN ('ADMIN', 'RECEPTIONIST', 'DOCTOR'))
);

CREATE TABLE IF NOT EXISTS audit_log (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    occurred_at    DATETIME(3) NOT NULL,
    actor_user_id  BIGINT NULL,
    actor_username VARCHAR(50) NULL,
    actor_role     VARCHAR(20) NULL,
    action         VARCHAR(50) NOT NULL,
    target_type    VARCHAR(30) NULL,
    target_id      VARCHAR(64) NULL,
    outcome        VARCHAR(10) NOT NULL,
    details        JSON NULL,
    ip_address     VARCHAR(45) NULL,
    session_ref    CHAR(64) NULL,
    prev_hash      CHAR(64) NOT NULL,
    row_hash       CHAR(64) NOT NULL,
    INDEX idx_audit_occurred_at (occurred_at),
    INDEX idx_audit_actor (actor_user_id),
    INDEX idx_audit_action (action),
    INDEX idx_audit_target (target_type, target_id),
    CONSTRAINT chk_audit_outcome CHECK (outcome IN ('SUCCESS', 'FAILURE', 'DENIED'))
);

CREATE TABLE IF NOT EXISTS audit_chain_head (
    id        TINYINT PRIMARY KEY,
    last_hash CHAR(64) NOT NULL
);

INSERT IGNORE INTO audit_chain_head (id, last_hash) VALUES (1, REPEAT('0', 64));

-- Append-only: single-statement triggers (no BEGIN...END) so Spring's script runner can execute them.
DROP TRIGGER IF EXISTS audit_log_no_update;
CREATE TRIGGER audit_log_no_update BEFORE UPDATE ON audit_log FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'audit_log is append-only';

DROP TRIGGER IF EXISTS audit_log_no_delete;
CREATE TRIGGER audit_log_no_delete BEFORE DELETE ON audit_log FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'audit_log is append-only';

-- ---------------------------------------------------------------------------
-- Role-based access changes (docs/SECURITY_SPEC.md 9.3, 9.4)
-- ---------------------------------------------------------------------------

-- Patients are archived, never deleted.
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS
               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'patients' AND COLUMN_NAME = 'archived') = 0,
              'ALTER TABLE patients ADD COLUMN archived BOOLEAN NOT NULL DEFAULT FALSE, ADD COLUMN archived_at DATETIME(3) NULL, ADD COLUMN archived_by BIGINT NULL',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- Data minimization: a scheduling system does not need payroll data.
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS
               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'doctors' AND COLUMN_NAME = 'salary') > 0,
              'ALTER TABLE doctors DROP COLUMN salary',
              'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
