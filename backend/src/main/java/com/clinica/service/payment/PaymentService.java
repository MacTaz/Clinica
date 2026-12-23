package com.clinica.service.payment;

import com.clinica.dto.payment.PaymentRequest;
import com.clinica.dto.payment.PaymentResponse;
import com.clinica.exception.InvalidRecordDataException;
import com.clinica.exception.ResourceInUseException;
import com.clinica.exception.ResourceNotFoundException;
import com.clinica.model.appointment.Appointment;
import com.clinica.model.audit.AuditOutcome;
import com.clinica.model.appointment.AppointmentStatus;
import com.clinica.model.payment.Payment;
import com.clinica.model.payment.PaymentMethod;
import com.clinica.repository.appointment.AppointmentRepository;
import com.clinica.repository.payment.PaymentRepository;
import com.clinica.service.audit.Actor;
import com.clinica.service.audit.AuditService;
import java.util.Map;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class PaymentService {

    // Card installments: the bank pays the clinic in full, so this is still one PAID payment
    private static final Set<Integer> INSTALLMENT_TERMS = Set.of(3, 6, 12);
    private static final BigDecimal INSTALLMENT_MIN_AMOUNT = new BigDecimal("10000.00");

    private final PaymentRepository paymentRepository;
    private final AppointmentRepository appointmentRepository;
    private final AuditService audit;

    public PaymentService(PaymentRepository paymentRepository,
                          AppointmentRepository appointmentRepository,
                          AuditService audit) {
        this.paymentRepository = paymentRepository;
        this.appointmentRepository = appointmentRepository;
        this.audit = audit;
    }

    // Per API_CONTRACT.md: POST /appointments/{id}/payment → 201 + Payment, one per appointment
    public PaymentResponse recordPayment(Long appointmentId, PaymentRequest request) {
        Appointment appointment = appointmentRepository.findById(appointmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Appointment not found"));

        // Appointment must be COMPLETED before a payment can be recorded
        if (appointment.getStatus() != AppointmentStatus.COMPLETED) {
            throw new InvalidRecordDataException("Payment can only be recorded for a completed appointment.");
        }

        if (paymentRepository.findByAppointmentId(appointmentId).isPresent()) {
            throw new ResourceInUseException("Payment already recorded for this appointment.");
        }

        // amount (> 0) and method (CASH/CARD/GCASH) are validated on PaymentRequest via @Valid
        Payment payment = new Payment();
        payment.setAppointment(appointment);
        payment.setAmount(request.amount());
        applyMethodDetails(payment, request);
        applyInstallment(payment, request);
        payment.markPaid(request.method()); // Sets status PAID and paidAt = now
        appointment.setStatus(AppointmentStatus.PAID);
        appointmentRepository.save(appointment);

        Payment saved = paymentRepository.save(payment);
        audit.record("PAYMENT_RECORDED", AuditOutcome.SUCCESS, Actor.current(), "APPOINTMENT",
                appointmentId.toString(), Map.of("method", request.method().name()));
        return toResponse(saved);
    }

    /**
     * Records a payment that was completed through an online payment gateway
     * (e.g. PayMongo). Called by PayMongoPaymentService after receiving a
     * verified webhook event. Idempotent: silently returns existing record if
     * gateway_reference is already stored (webhook retry safety).
     *
     * @param appointmentId    Clinica appointment ID from webhook metadata
     * @param amount           Amount in PHP (already converted from centavos)
     * @param method           GCASH or CARD (derived from payment source type)
     * @param gatewayName      e.g. "PAYMONGO_SANDBOX"
     * @param gatewayReference PayMongo payment ID (pay_xxx)
     * @param cardLast4        Last 4 digits of card, or null if wallet
     */
    public PaymentResponse recordGatewayPayment(Long appointmentId, BigDecimal amount,
            PaymentMethod method, String gatewayName, String gatewayReference, String cardLast4) {

        // Idempotency: skip if we already stored this gateway payment reference
        if (paymentRepository.findByGatewayReference(gatewayReference).isPresent()) {
            return toResponse(paymentRepository.findByGatewayReference(gatewayReference).get());
        }

        Appointment appointment = appointmentRepository.findById(appointmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Appointment not found for id: " + appointmentId));

        if (paymentRepository.findByAppointmentId(appointmentId).isPresent()) {
            throw new ResourceInUseException("Payment already recorded for appointment: " + appointmentId);
        }

        Payment payment = new Payment();
        payment.setAppointment(appointment);
        payment.setAmount(amount);
        payment.setGatewayName(gatewayName);
        payment.setGatewayReference(gatewayReference);

        // Set method-specific fields to satisfy chk_payments_method_details gateway branch
        if (method == PaymentMethod.CARD) {
            payment.setCardLast4(cardLast4 != null ? cardLast4 : "0000");
            payment.setApprovalCode(gatewayReference); // PayMongo pay_xxx as approval ref
        } else {
            // GCASH gateway branch: gcash_reference holds the PayMongo payment ID
            payment.setGcashReference(gatewayReference);
        }

        payment.markPaid(method);
        appointment.setStatus(AppointmentStatus.PAID);
        appointmentRepository.save(appointment);

        return toResponse(paymentRepository.save(payment));
    }

    // Per API_CONTRACT.md: GET /payments → 200 + Payment[]
    public List<PaymentResponse> getAllPayments() {
        List<PaymentResponse> result = paymentRepository.findAll().stream()
                .map(this::toResponse)
                .toList();
        audit.record("PAYMENT_LIST_VIEWED", AuditOutcome.SUCCESS, Actor.current(), null, null,
                Map.of("count", result.size()));
        return result;
    }

    // Each method requires its own fields and forbids the others' (mirrored by chk_payments_method_details)
    private void applyMethodDetails(Payment payment, PaymentRequest request) {
        PaymentMethod method = request.method();
        String receivedBy = normalize(request.receivedBy());
        String cardLast4 = normalize(request.cardLast4());
        String approvalCode = normalize(request.approvalCode());
        String gcashReference = normalize(request.gcashReference());

        switch (method) {
            case CASH -> {
                if (receivedBy == null) {
                    throw new InvalidRecordDataException("receivedBy is required for CASH payments.");
                }
                if (receivedBy.length() > 100) {
                    throw new InvalidRecordDataException("receivedBy must be at most 100 characters.");
                }
                rejectIfPresent(method, "cardLast4", cardLast4);
                rejectIfPresent(method, "approvalCode", approvalCode);
                rejectIfPresent(method, "gcashReference", gcashReference);
            }
            case CARD -> {
                if (cardLast4 == null || !cardLast4.matches("\\d{4}")) {
                    throw new InvalidRecordDataException("cardLast4 must be exactly 4 digits.");
                }
                if (approvalCode == null || !approvalCode.matches("[A-Za-z0-9]{1,12}")) {
                    throw new InvalidRecordDataException("approvalCode must be 1 to 12 letters or digits.");
                }
                rejectIfPresent(method, "receivedBy", receivedBy);
                rejectIfPresent(method, "gcashReference", gcashReference);
            }
            case GCASH -> {
                if (gcashReference == null || !gcashReference.matches("\\d{13}")) {
                    throw new InvalidRecordDataException("gcashReference must be exactly 13 digits.");
                }
                rejectIfPresent(method, "receivedBy", receivedBy);
                rejectIfPresent(method, "cardLast4", cardLast4);
                rejectIfPresent(method, "approvalCode", approvalCode);
            }
            case INSURANCE -> {
                if (approvalCode == null || approvalCode.isEmpty()) {
                    throw new InvalidRecordDataException("approvalCode (claim or approval reference) is required for INSURANCE.");
                }
                rejectIfPresent(method, "cardLast4", cardLast4);
                rejectIfPresent(method, "gcashReference", gcashReference);
            }
        }

        payment.setReceivedBy(receivedBy);
        payment.setCardLast4(cardLast4);
        payment.setApprovalCode(approvalCode);
        payment.setGcashReference(gcashReference);
    }

    // installmentMonths: 3, 6 or 12, only for CARD with amount >= 10,000.00 (mirrored by chk_payments_installment)
    private void applyInstallment(Payment payment, PaymentRequest request) {
        Integer months = toInstallmentTerm(request.installmentMonths());
        if (months != null) {
            if (request.method() != PaymentMethod.CARD) {
                throw new InvalidRecordDataException("installmentMonths is only allowed for CARD payments.");
            }
            if (request.amount().compareTo(INSTALLMENT_MIN_AMOUNT) < 0) {
                throw new InvalidRecordDataException("installmentMonths requires an amount of at least 10,000.00.");
            }
        }
        payment.setInstallmentMonths(months);
    }

    // Accepts only whole numbers 3, 6 or 12 (so 6.5 is rejected instead of truncated)
    private static Integer toInstallmentTerm(BigDecimal value) {
        if (value == null) return null;
        BigDecimal normalized = value.stripTrailingZeros();
        if (normalized.scale() > 0 || !INSTALLMENT_TERMS.contains(normalized.intValue())
                || normalized.compareTo(BigDecimal.valueOf(normalized.intValue())) != 0) {
            throw new InvalidRecordDataException("installmentMonths must be 3, 6 or 12.");
        }
        return normalized.intValue();
    }

    private static void rejectIfPresent(PaymentMethod method, String field, String value) {
        if (value != null) {
            throw new InvalidRecordDataException(field + " is not allowed for " + method + " payments.");
        }
    }

    // Trims input; blank strings count as not provided
    private static String normalize(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private PaymentResponse toResponse(Payment payment) {
        return new PaymentResponse(
                payment.getId(),
                payment.getAppointment().getId(),
                payment.getAmount(),
                payment.getMethod().name(),
                payment.getStatus().name(),
                payment.getPaidAt(),
                payment.getReceivedBy(),
                payment.getCardLast4(),
                payment.getApprovalCode(),
                payment.getGcashReference(),
                payment.getInstallmentMonths(),
                payment.getGatewayName(),
                payment.getGatewayReference()
        );
    }
}
