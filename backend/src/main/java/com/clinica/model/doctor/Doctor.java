package com.clinica.model.doctor;

import com.clinica.model.Person;
import jakarta.persistence.*;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "doctors")
public class Doctor extends Person {

    @OneToMany(mappedBy = "doctor", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    private List<DoctorSchedule> schedule = new ArrayList<>(); // Weekly schedule

    @Override
    public String displayRole() {
        return "Doctor";
    }

    public List<DoctorSchedule> getSchedule() { return schedule; }
    public void setSchedule(List<DoctorSchedule> schedule) {
        // Clear the Hibernate-tracked collection first so orphanRemoval deletes stale rows,
        // then re-populate it in place — replacing the reference would break dirty-tracking.
        this.schedule.clear();
        this.schedule.addAll(schedule);
        for (DoctorSchedule s : this.schedule) {
            s.setDoctor(this);
        }
    }
}