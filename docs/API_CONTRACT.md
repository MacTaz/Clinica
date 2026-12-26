# API Contract

Base URL (local dev): `http://localhost:8080/api`

This is the single source of truth for every endpoint. If backend and
frontend disagree with each other, this file is right and the code is
wrong — fix the code, not this file (unless the group agrees to change the
contract, in which case update this file first).

All request/response bodies are JSON. Dates are `YYYY-MM-DD`, times are
`HH:mm` (24-hour), datetimes are ISO-8601 (`YYYY-MM-DDTHH:mm:ss`).

## Patients

| Method | Endpoint | Body | Success | Notes |
|---|---|---|---|---|
| POST | `/patients` | `{name, age, contact, [ailment], [insuranceProvider]}` | 201 + Patient | ailment is optional on initial registration |
| GET | `/patients` | — | 200 + Patient[] | front desk: non-archived patients (`?archived=true` for archived), no medical history; doctor: linked patients only, with history |
| GET | `/patients/{id}` | — | 200 + Patient | front desk: no medical history; doctor: linked patients only (403 otherwise), with history |
| PUT | `/patients/{id}` | `{name, age, contact, [ailment], [insuranceProvider]}` | 200 + Patient | update patient details |
| POST | `/patients/{id}/history` | `{entry}` | 201 + Patient | doctor only, linked patient; `entry` 1-2000 characters |
| PUT | `/patients/{id}/medical-background` | `{background}` | 200 + Patient | doctor only, linked patient; blank clears it |
| PATCH | `/patients/{id}/archive` | — | 200 + Patient | front desk; replaces delete |
| PATCH | `/patients/{id}/restore` | — | 200 + Patient | front desk |

**Patient** shape:
```json
{ "id": 1, "name": "Jane Cruz", "age": 34, "contact": "0917...",
  "ailment": "Recurring migraines", "insuranceProvider": "Maxicare",
  "medicalHistory": ["First visit: migraines started 2 weeks ago"] }
```

## Doctors

| Method | Endpoint | Body | Success | Notes |
|---|---|---|---|---|
| POST | `/doctors` | `{name, age, contact, schedules}` | 201 + Doctor | |
| GET | `/doctors` | — | 200 + Doctor[] | |
| PUT | `/doctors/{id}` | `{name, age, contact, schedules}` | 200 + Doctor | updates doctor details or schedules |
| DELETE | `/doctors/{id}` | — | 204 | 409 if the doctor still has appointments |

**Doctor** shape:
```json
{ "id": 1, "name": "Dr. Reyes", "age": 41, "contact": "0917...",
  "schedules": [ { "id": 1, "dayOfWeek": "MONDAY", "startTime": "09:00", "endTime": "12:00" } ] }
```

## Appointments

| Method | Endpoint | Body | Success | Notes |
|---|---|---|---|---|
| GET | `/appointments/availability?date={yyyy-mm-dd}` | — | 200 + DoctorAvailability[] | |
| POST | `/appointments` | `{patientId, doctorId, appointmentDate, startTime, [ailment], [paymentMethod]}` | 201 + Appointment | 400 invalid, 409 slot taken |
| GET | `/appointments` | — | 200 + Appointment[] | |
| PATCH | `/appointments/{id}/complete` | — | 200 + Appointment | marks status as COMPLETED |
| DELETE | `/appointments/{id}` | — | 204 | also deletes its payment, if any |

**DoctorAvailability** shape (response of the availability endpoint):
```json
{ "doctorId": 1, "doctorName": "Dr. Reyes", "freeSlots": ["09:00", "09:30", "10:00"] }
```

**Appointment** shape:
```json
{ "id": 1, "patient": { "id": 1, "name": "Jane Cruz" },
  "doctor": { "id": 1, "name": "Dr. Reyes" },
  "appointmentDate": "2026-10-02", "startTime": "09:00",
  "ailment": "Recurring migraines", "paymentMethod": "CASH",
  "status": "SCHEDULED" }
```

## Payments

| Method | Endpoint | Body | Success | Notes |
|---|---|---|---|---|
| POST | `/appointments/{id}/payment` | `{amount, method, [receivedBy], [cardLast4], [approvalCode], [gcashReference], [installmentMonths]}` | 201 + Payment | manual payment recording; 404 no such appointment, 409 already paid, 400 invalid |
| GET | `/payments` | — | 200 + Payment[] | list all payments |
| POST | `/appointments/{id}/paymongo-checkout` | — | 200 + `{checkoutUrl}` | creates hosted PayMongo Checkout Session |
| POST | `/webhooks/paymongo` | PayMongo Event JSON | 200 | receives PayMongo webhook event (async/idempotent) |

**Payment** shape:
```json
{ "id": 1, "appointmentId": 1, "amount": 800.00, "method": "CASH",
  "status": "PAID", "paidAt": "2026-10-02T10:15:00",
  "receivedBy": "Ana", "cardLast4": null, "approvalCode": null, "gcashReference": null,
  "installmentMonths": null, "gatewayName": null, "gatewayReference": null }
```

`method` is one of `CASH`, `CARD`, `GCASH`, `INSURANCE`. `status` is one of `UNPAID`, `PAID`;
recording a payment always sets `PAID` and `paidAt`.

Method-specific fields. Each method requires its own fields; the fields of
the other methods must be omitted or `null`. Values are trimmed, and blank
strings count as omitted.

| method | Required fields | Format |
|---|---|---|
| `CASH` | `receivedBy` | staff name, up to 100 characters |
| `CARD` | `cardLast4`, `approvalCode` | `cardLast4`: exactly 4 digits (never the full card number); `approvalCode`: 1–12 letters or digits from POS receipt (or gateway payment ID) |
| `GCASH` | `gcashReference` | exactly 13 digits (or gateway payment ID for online checkout) |
| `INSURANCE` | `approvalCode` | LOA / Approval Reference Number |

Card installments: `installmentMonths` is optional and may be `3`, `6` or
`12`, only when `method` is `CARD` and `amount` is at least `10000.00`;
omit it or send `null` for a straight payment. The bank pays the clinic in
full, so an installment payment is still one `PAID` payment for the full
amount; only the term is recorded.

Online Payments (PayMongo):
- `POST /appointments/{id}/paymongo-checkout` initializes a checkout session and returns a hosted URL (`checkoutUrl`).
- When paid, the PayMongo webhook (`POST /api/webhooks/paymongo`) records the payment with `gatewayName: "PAYMONGO_SANDBOX"`, `gatewayReference`, and automatically marks the appointment and payment as `PAID`.

Recording a payment fails with:
- **404** if the appointment doesn't exist.
- **409** if the appointment already has a payment.
- **400** if `amount` is missing, not greater than 0, or has more than 8
  integer digits or 2 decimal places; if `method` is missing or not one of
  `CASH`, `CARD`, `GCASH`, `INSURANCE` (case-sensitive); if a method-specific field is
  missing, badly formatted, or belongs to another method; if
  `installmentMonths` is not a whole 3, 6 or 12, or is set for a non-CARD
  payment or an amount under 10000.00; or if the body is malformed JSON.

## Errors

Every non-2xx response has this shape:
```json
{ "status": 400, "message": "age must not be negative" }
```

| HTTP status | Thrown by | Meaning |
|---|---|---|
| 400 | `InvalidRecordDataException` | validation failed |
| 404 | `ResourceNotFoundException` | id doesn't exist |
| 409 | `SlotUnavailableException` | double-booked slot |
| 409 | `ResourceInUseException` | delete blocked (e.g. doctor has appointments) |
