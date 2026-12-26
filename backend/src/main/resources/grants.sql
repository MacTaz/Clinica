-- Runtime privileges for the application account (docs/SECURITY_SPEC.md 7.5, control 4).
-- Runs after schema.sql, as the schema owner (clinica_owner, which holds GRANT OPTION on this database), on
-- every startup. MySQL cannot grant on a table that does not exist yet, so this cannot live in the Docker
-- init script. The database name is looked up so the same file serves clinica and clinica_test.
--
-- clinica_app may read and write the application tables, but on the audit trail it may only append:
--   audit_log         SELECT, INSERT                (no UPDATE, no DELETE)
--   audit_chain_head  SELECT, UPDATE                (the chain's last hash moves forward)
-- A new table needs a block here, or the application cannot touch it.

SET @sql = CONCAT('GRANT SELECT, INSERT, UPDATE, DELETE ON `', DATABASE(), '`.`doctors` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('GRANT SELECT, INSERT, UPDATE, DELETE ON `', DATABASE(), '`.`doctor_schedules` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('GRANT SELECT, INSERT, UPDATE, DELETE ON `', DATABASE(), '`.`patients` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('GRANT SELECT, INSERT, UPDATE, DELETE ON `', DATABASE(), '`.`patient_medical_history` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('GRANT SELECT, INSERT, UPDATE, DELETE ON `', DATABASE(), '`.`appointments` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('GRANT SELECT, INSERT, UPDATE, DELETE ON `', DATABASE(), '`.`payments` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('GRANT SELECT, INSERT, UPDATE, DELETE ON `', DATABASE(), '`.`users` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('GRANT SELECT, INSERT ON `', DATABASE(), '`.`audit_log` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = CONCAT('GRANT SELECT, UPDATE ON `', DATABASE(), '`.`audit_chain_head` TO ''clinica_app''@''%''');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
