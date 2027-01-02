package com.smartsched.scheduler.engine;

import com.smartsched.academicyear.entity.AcademicYear;
import com.smartsched.facultyassignment.entity.FacultyAssignment;
import com.smartsched.room.entity.Room;
import com.smartsched.scheduler.enums.WorkingDay;
import com.smartsched.studentclass.entity.StudentClass;
import lombok.Builder;
import lombok.Getter;

import java.util.List;
import java.util.Set;

@Getter
@Builder
public class SchedulerContext {

    private StudentClass studentClass;

    private AcademicYear academicYear;

    private List<FacultyAssignment> assignments;

    private List<Room> rooms;

    private Set<String> unavailableFacultySlots;

    private int workingDays;

    private int periodsPerDay;

    private SchedulerState state;

    public static String unavailableSlotKey(
            Long facultyId,
            WorkingDay day,
            Integer period
    ) {
        return facultyId + "_" + day + "_" + period;
    }

    public boolean isFacultyUnavailable(
            Long facultyId,
            WorkingDay day,
            int period
    ) {
        return unavailableFacultySlots != null
                && unavailableFacultySlots.contains(
                unavailableSlotKey(facultyId, day, period)
        );
    }
}