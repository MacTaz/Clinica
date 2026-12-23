package com.clinica.dto.doctor;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import java.util.List;

public record DoctorRequest(
        @NotBlank String name,
        @Min(0) int age,
        @NotBlank String contact,
        @NotEmpty List<ScheduleBlock> schedules) {

    public record ScheduleBlock(String dayOfWeek, String startTime, String endTime) {
    }
}
