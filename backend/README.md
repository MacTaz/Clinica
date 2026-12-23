# Clinica Backend

The REST API backend for the Clinica Medical Office Management System, built with **Java 21**, **Spring Boot 4.1.x**, **Spring Data JPA**, and **MySQL 8.4**.

---

## 🛠️ Tech Stack & Requirements

- **Java**: JDK 21
- **Framework**: Spring Boot 4.1.0 (Spring Web, Spring Data JPA, Hibernate, Jakarta Validation)
- **Database**: MySQL 8.4
- **Build Tool**: Apache Maven (Wrapper included: `./mvnw` or `mvnw.cmd`)

---

## ⚙️ Environment Configuration

1. Copy `.env.example` to create `.env` (or pass environment variables directly):
   - **Linux / macOS**:
     ```bash
     cp .env.example .env
     ```
   - **Windows (PowerShell / Command Prompt)**:
     ```powershell
     copy .env.example .env
     ```

2. Environment Variables Overview:

| Variable | Default Value | Description |
|---|---|---|
| `DB_URL` | `jdbc:mysql://localhost:3306/clinica` | JDBC connection URL to MySQL database |
| `DB_USERNAME` | `clinica` | MySQL database user |
| `DB_PASSWORD` | `clinica` | MySQL database password |
| `SERVER_PORT` | `8080` | Port for the Spring Boot server |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:5173` | Comma-separated list of allowed frontend origins |
| `PAYMONGO_SECRET_KEY` | *(empty)* | PayMongo Sandbox Secret API key (`sk_test_...`) |
| `PAYMONGO_WEBHOOK_SECRET` | *(empty)* | PayMongo Webhook Secret signature (`whsk_...`) |
| `PAYMONGO_SUCCESS_URL` | `http://localhost:5173/payments?status=success` | Redirect URL on successful online checkout |
| `PAYMONGO_CANCEL_URL` | `http://localhost:5173/payments?status=cancelled` | Redirect URL on cancelled checkout |

---

## 🚀 Running the Application

### 1. Start MySQL
Ensure MySQL 8.4 is running. You can run the provided Docker Compose file from the repository root:
```bash
docker compose up -d
```

### 2. Start the Spring Boot Application
- **Linux / macOS**:
  ```bash
  ./mvnw spring-boot:run
  ```
- **Windows**:
  ```powershell
  .\mvnw.cmd spring-boot:run
  ```

The server starts at **`http://localhost:8080`** with the REST API base URL at **`http://localhost:8080/api`**.

> **Note on Database Initialization**: `schema.sql` automatically executes on startup to create and update all tables, check constraints, and indexes idempotently. You do not need to manually import any SQL dump.

---

## 🧪 Testing and Building

- **Run Tests**:
  ```bash
  ./mvnw test          # On Windows: .\mvnw.cmd test
  ```

- **Build Executable JAR**:
  ```bash
  ./mvnw clean package # On Windows: .\mvnw.cmd clean package
  ```
  The packaged JAR will be located in `target/clinica-backend-0.1.0.jar`.

---

## 📂 Package Architecture

```
com.clinica
├── ClinicaApplication.java        # Application bootstrap entry point
├── client/paymongo/               # PayMongo REST client integration
├── config/                        # CORS (WebConfig) & PayMongo beans
├── controller/                    # Thin REST controllers
│   ├── appointment/               # AppointmentController
│   ├── doctor/                    # DoctorController
│   ├── patient/                   # PatientController
│   └── payment/                   # PaymentController, PayMongoCheckoutController
├── dto/                           # Immutable request/response records
├── exception/                     # Custom domain exceptions & GlobalExceptionHandler
├── model/                         # JPA entities & mapped superclasses
├── repository/                    # Spring Data JPA repositories
└── service/                       # Business logic, schedule slot engines & validations
```

---

## 📖 Related Documentation

- [API Contract (`../docs/API_CONTRACT.md`)](../docs/API_CONTRACT.md) — Endpoint specifications, request/response bodies, and HTTP status codes.
- [Data Model (`../docs/DATA_MODEL.md`)](../docs/DATA_MODEL.md) — Database schema, relationships, and check constraints.

## Database accounts (docs/SECURITY_SPEC.md 7.5)

The database has two accounts, created by `docker/mysql-init/01-accounts.sh` when the MySQL volume is first created:

| Account | Used for | Can do |
| --- | --- | --- |
| `clinica_owner` | `schema.sql` and `grants.sql` at startup | create and change tables and triggers, hand out table privileges |
| `clinica_app` | the running application (`DB_USERNAME`) | read and write the application tables; on `audit_log` only SELECT and INSERT |

1. Copy the root `.env.example` to `.env` and fill in three passwords (letters and digits only). Compose refuses to start without them.
2. In `backend/.env` set `DB_USERNAME=clinica_app`, `DB_PASSWORD`, `DB_OWNER_USERNAME=clinica_owner` and `DB_OWNER_PASSWORD` to match.
3. A new table needs a block in `src/main/resources/grants.sql`, or the application cannot read it.

The accounts are only created on an empty volume. To move an existing dev database to them, run `docker compose down -v` (this **deletes** the data in the volume) and start again. To keep running on the old single `clinica` account for now, set `CLINICA_GRANTS=grants-none` in `backend/.env`; the audit log is then not protected by privileges, only by the triggers and the hash chain.

## Tests

`./mvnw test` runs everything: unit tests, and integration tests (MockMvc against the real application and a real MySQL, never H2: triggers, constraints and grants are MySQL-specific).
The integration tests wipe the application tables of their database, so give them a disposable one. The Docker init script creates `clinica_test` next to `clinica`. Set, in `backend/.env` or the environment:

```
CLINICA_TEST_DB_URL=jdbc:mysql://localhost:3306/clinica_test
CLINICA_TEST_APP_PASSWORD=<password of clinica_app>
CLINICA_TEST_OWNER_PASSWORD=<password of clinica_owner>
```

What they cover (docs/SECURITY_SPEC.md 12): the endpoint x role access matrix, generated from the controller mappings so a new endpoint without an expectation fails the build; field filtering and the doctor-patient link; sign-in, lockout and sessions with a movable clock; audit completeness, integrity (privileges, triggers, hash chain, fail-closed) and "no secrets in logs".
Each run appends one line per test to `target/test-evidence.csv` (date, commit, environment, test, result, tester). The matrix pass rate, audit completeness and BCrypt login latency are printed at the end of the output.
Not covered: the 15 minute idle expiry (the servlet container's job, not visible through MockMvc).

