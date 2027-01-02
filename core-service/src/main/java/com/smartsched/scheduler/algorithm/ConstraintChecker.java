package com.smartsched.scheduler.algorithm;

import com.smartsched.faculty.entity.Faculty;
import com.smartsched.facultyavailability.repository.FacultyAvailabilityRepository;
import com.smartsched.room.entity.Room;
import com.smartsched.scheduler.engine.SchedulerContext;
import com.smartsched.scheduler.engine.SchedulerState;
import com.smartsched.scheduler.engine.SchedulerValidator;
import com.smartsched.scheduler.enums.WorkingDay;
import com.smartsched.studentclass.entity.StudentClass;
import com.smartsched.subject.entity.Subject;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Set;

@Slf4j
@Component
@RequiredArgsConstructor
public class ConstraintChecker {
    private final FacultyAvailabilityRepository availabilityRepository;
    private final SchedulerValidator validator;

    /**
     * Main method to check if allocation is possible.
     * Validates:
     * - Room type compatibility with subject type
     * - Faculty availability
     * - Resource availability (class, faculty, room)
     *
     * @param studentClass The student class
     * @param faculty The faculty member
     * @param room The room to allocate
     * @param day The day of the week
     * @param period The period number
     * @param state Current scheduler state
     * @param subject The subject to schedule
     * @return true if allocation is possible, false otherwise
     */
    public boolean canAllocate(
            StudentClass studentClass,
            Faculty faculty,
            Room room,
            WorkingDay day,
            int period,
            SchedulerState state,
            Subject subject,
            Set<String> unavailableFacultySlots
    ) {

        // FIX: Check room type compatibility with subject type
        // This prevents theory subjects from being allocated to lab rooms and vice versa
        if (!validator.isRoomTypeCompatible(subject, room)) {
            log.debug(
                    "[REJECT] Room Type Incompatible | {} | Subject requires Lab: {} | Room Type: {}",
                    subject.getSubjectCode(),
                    subject.getRequiresLabRoom(),
                    room.getRoomType()
            );
            return false;
        }

        // Check in-memory resource availability before availability lookup
        if (!state.isClassFree(studentClass.getId(), day, period)
                || !state.isFacultyFree(faculty.getId(), day, period)
                || !state.isRoomFree(room.getId(), day, period)) {
            return false;
        }

        // Check preloaded faculty availability
        return !isFacultyUnavailable(faculty.getId(), day, period, unavailableFacultySlots);
    }

    /**
     * Backward compatibility method (without subject parameter).
     * Used when subject type validation is not available.
     * Note: This method does NOT validate room type compatibility.
     *
     * @param studentClass The student class
     * @param faculty The faculty member
     * @param room The room to allocate
     * @param day The day of the week
     * @param period The period number
     * @param state Current scheduler state
     * @param unavailableFacultySlots Preloaded unavailable faculty slots
     * @return true if resources are available, false otherwise
     */
    public boolean canAllocate(
            StudentClass studentClass,
            Faculty faculty,
            Room room,
            WorkingDay day,
            int period,
            SchedulerState state,
            Set<String> unavailableFacultySlots
    ) {
        // Check in-memory resource availability before availability lookup
        if (!state.isClassFree(studentClass.getId(), day, period)
                || !state.isFacultyFree(faculty.getId(), day, period)
                || !state.isRoomFree(room.getId(), day, period)) {
            return false;
        }

        // Check preloaded faculty availability
        return !isFacultyUnavailable(faculty.getId(), day, period, unavailableFacultySlots);
    }

    private boolean isFacultyUnavailable(
            Long facultyId,
            WorkingDay day,
            int period,
            Set<String> unavailableFacultySlots
    ) {
        return unavailableFacultySlots != null
                && unavailableFacultySlots.contains(
                SchedulerContext.unavailableSlotKey(facultyId, day, period)
        );
    }
}