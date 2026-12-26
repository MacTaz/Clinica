package com.clinica.dto.doctor;

import java.util.List;

public record DoctorResponse(
        Long id, String name, int age, String contact,
        List<ScheduleBlock> schedules) {

    public record ScheduleBlock(Long id, String dayOfWeek, String startTime, String endTime) {
    }
}
