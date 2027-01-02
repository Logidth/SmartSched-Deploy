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

    private Set<String> bookedFacultySlots;

    private Set<String> bookedRoomSlots;

    private int workingDays;

    private int periodsPerDay;

    private SchedulerState state;

    public static String slotKey(
            Long id,
            WorkingDay day,
            Integer period
    ) {
        return id + "_" + day + "_" + period;
    }

    public static String unavailableSlotKey(
            Long facultyId,
            WorkingDay day,
            Integer period
    ) {
        return slotKey(facultyId, day, period);
    }

    public boolean isFacultyUnavailable(
            Long facultyId,
            WorkingDay day,
            int period
    ) {
        return unavailableFacultySlots != null
                && unavailableFacultySlots.contains(
                slotKey(facultyId, day, period)
        );
    }

    public boolean isFacultyBookedElsewhere(
            Long facultyId,
            WorkingDay day,
            int period
    ) {
        return bookedFacultySlots != null
                && bookedFacultySlots.contains(
                slotKey(facultyId, day, period)
        );
    }

    public boolean isRoomBookedElsewhere(
            Long roomId,
            WorkingDay day,
            int period
    ) {
        return bookedRoomSlots != null
                && bookedRoomSlots.contains(
                slotKey(roomId, day, period)
        );
    }
}