# Data Model

Mirrors `schema.sql`. Keep field names identical here, in the entity
classes, and in the API contract — this is what keeps both sides in sync.

## doctors
| Column | Type | Notes |
|---|---|---|
| id | BIGINT | PK |
| name | VARCHAR(100) | required |
| age | INT | 0–150 |
| contact | VARCHAR(30) | required |

## doctor_schedules
| Column | Type | Notes |
|---|---|---|
| id | BIGINT | PK |
| doctor_id | BIGINT | FK -> doctors(id) |
| day_of_week | VARCHAR(9) | MONDAY..SUNDAY |
| start_time | TIME | on the hour/half hour |
| end_time | TIME | later than start_time |

## patients
| Column | Type | Notes |
|---|---|---|
| id | BIGINT | PK |
| name | VARCHAR(100) | required |
| age | INT | 0–150 |
| contact | VARCHAR(30) | required |
| ailment | VARCHAR(255) | required |
| insurance_provider | VARCHAR(100) | optional |
| archived | BOOLEAN | default FALSE; patients are archived, never deleted |
| archived_at | DATETIME(3) | optional |
| archived_by | BIGINT | optional; id of the user who archived |

## patient_medical_history
| Column | Type | Notes |
|---|---|---|
| patient_id | BIGINT | PK part 1, FK -> patients(id) |
| entry_order | INT | PK part 2 |
| entry | TEXT | required |

## appointments
| Column | Type | Notes |
|---|---|---|
| id | BIGINT | PK |
| patient_id | BIGINT | FK -> patients(id) |
| doctor_id | BIGINT | FK -> doctors(id) |
| appointment_date | DATE | required |
| start_time | TIME | 30-minute slots |
| status | VARCHAR(20) | SCHEDULED, COMPLETED, PAID |
| payment_method | VARCHAR(20) | optional (CASH, CARD, GCASH, INSURANCE) |
| ailment | VARCHAR(255) | optional |

Unique per doctor+date+start_time, and per patient+date+start_time.

## payments
| Column | Type | Notes |
|---|---|---|
| id | BIGINT | PK |
| appointment_id | BIGINT | FK -> appointments(id), unique |
| amount | DECIMAL(10,2) | not negative (API requires greater than 0) |
| method | VARCHAR(20) | CASH, CARD, GCASH, INSURANCE |
| status | VARCHAR(10) | UNPAID, PAID |
| paid_at | DATETIME | set when status = PAID, null while UNPAID |
| received_by | VARCHAR(100) | CASH only: staff who received the cash |
| card_last4 | CHAR(4) | CARD only: last 4 digits of the card, never the full number |
| approval_code | VARCHAR(100) | CARD: 1–12 letters/digits POS terminal receipt or gateway payment ID; INSURANCE: LOA reference |
| gcash_reference | CHAR(13) | GCASH only: 13-digit GCash reference number (or gateway payment ID) |
| installment_months | TINYINT | CARD with amount >= 10,000.00 only: 3, 6 or 12; NULL = straight payment. The bank pays the clinic in full, so the row is still one full PAID payment |
| gateway_name | VARCHAR(30) | Online gateway identifier (e.g., 'PAYMONGO_SANDBOX'); NULL for manual payments |
| gateway_reference | VARCHAR(100) | Online gateway reference identifier (e.g. PayMongo `pay_xxx` / `cs_xxx`) |

Named CHECK constraints (the database copy of the Java validation):
- `chk_payments_method`: method is CASH, CARD, GCASH, or INSURANCE.
- `chk_payments_status`: status is UNPAID or PAID.
- `chk_payments_paid_at`: PAID rows have paid_at; UNPAID rows don't.
- `chk_payments_method_details`: each payment method and payment mode (manual vs gateway) has exactly its required detail columns filled in; the others are null.
- `chk_payments_installment`: installment_months is NULL, or 3/6/12 on a CARD payment of at least 10,000.00.

Databases created before these columns and constraints existed are
upgraded in place by guarded `ALTER` statements at the end of `schema.sql`
(each checks `information_schema` first, so startup stays idempotent).

