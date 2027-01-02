package com.smartsched.scheduler.algorithm;

import com.smartsched.academicyear.entity.AcademicYear;
import com.smartsched.common.enums.RoomType;
import com.smartsched.faculty.entity.Faculty;
import com.smartsched.facultyavailability.repository.FacultyAvailabilityRepository;
import com.smartsched.room.entity.Room;
import com.smartsched.room.repository.RoomRepository;
import com.smartsched.scheduler.config.SchedulerConfig;
import com.smartsched.scheduler.engine.SchedulerContext;
import com.smartsched.scheduler.engine.SchedulerState;
import com.smartsched.scheduler.engine.SchedulerValidator;
import com.smartsched.scheduler.entity.TimetableEntry;
import com.smartsched.scheduler.enums.WorkingDay;
import com.smartsched.scheduler.optimizer.TimetableEvaluator;
import com.smartsched.scheduler.optimizer.TimetableOptimizerImpl;
import com.smartsched.studentclass.entity.StudentClass;
import com.smartsched.subject.entity.Subject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PreloadedAvailabilityTest {

    @Mock
    private FacultyAvailabilityRepository availabilityRepository;

    @Mock
    private SchedulerValidator validator;

    @Mock
    private RoomRepository roomRepository;

    @Mock
    private ScheduleScorer scorer;

    @Mock
    private TimetableEvaluator evaluator;

    private StudentClass studentClass(Long id) {
        StudentClass sc = new StudentClass();
        sc.setId(id);
        return sc;
    }

    private Faculty faculty(Long id) {
        Faculty f = new Faculty();
        f.setId(id);
        f.setName("Prof " + id);
        f.setMaxWeeklyHours(20);
        return f;
    }

    private Room room(Long id, RoomType type) {
        Room r = new Room();
        r.setId(id);
        r.setRoomNumber("R" + id);
        r.setRoomType(type);
        return r;
    }

    private Subject theorySubject(Long id) {
        Subject s = new Subject();
        s.setId(id);
        s.setSubjectCode("SUB" + id);
        s.setRequiresLabRoom(false);
        s.setContinuousPeriods(1);
        return s;
    }

    @Test
    void constraintCheckerUsesPreloadedSetAndNeverQueriesRepository() {
        ConstraintChecker checker = new ConstraintChecker(availabilityRepository, validator);
        SchedulerState state = new SchedulerState();
        StudentClass sc = studentClass(1L);
        Faculty f = faculty(2L);
        Room r = room(3L, RoomType.CLASSROOM);
        Subject s = theorySubject(4L);

        when(validator.isRoomTypeCompatible(s, r)).thenReturn(true);

        Set<String> unavailable = Set.of(
                SchedulerContext.unavailableSlotKey(2L, WorkingDay.MONDAY, 1)
        );

        assertFalse(checker.canAllocate(sc, f, r, WorkingDay.MONDAY, 1, state, s, unavailable));
        assertTrue(checker.canAllocate(sc, f, r, WorkingDay.MONDAY, 2, state, s, unavailable));

        assertFalse(checker.canAllocate(sc, f, r, WorkingDay.MONDAY, 1, state, unavailable));
        assertTrue(checker.canAllocate(sc, f, r, WorkingDay.MONDAY, 2, state, unavailable));

        verify(availabilityRepository, never())
                .existsByFacultyIdAndDayAndPeriodAndAvailableFalse(any(), any(), any());
    }

    @Test
    void candidateGeneratorReusesContextRoomsAndPreloadedUnavailableSet() {
        ConstraintChecker checker = new ConstraintChecker(availabilityRepository, validator);
        CandidateGenerator generator = new CandidateGenerator(
                checker, roomRepository, new SchedulerConfig(), scorer
        );

        StudentClass sc = studentClass(1L);
        Faculty f = faculty(2L);
        Room r = room(3L, RoomType.CLASSROOM);
        Subject s = theorySubject(4L);
        AcademicYear ay = new AcademicYear();
        ay.setId(5L);

        Set<String> unavailable = Set.of(
                SchedulerContext.unavailableSlotKey(2L, WorkingDay.MONDAY, 1)
        );

        List<ScheduleCandidate> candidates = generator.generateCandidates(
                sc, f, s, ay, new SchedulerState(), List.of(r), unavailable
        );

        assertFalse(candidates.isEmpty());
        assertTrue(candidates.stream().noneMatch(
                c -> c.getDay() == WorkingDay.MONDAY && c.getPeriod() == 1
        ));
        verifyNoInteractions(roomRepository);
        verify(availabilityRepository, never())
                .existsByFacultyIdAndDayAndPeriodAndAvailableFalse(any(), any(), any());
    }

    @Test
    void optimizerUsesPreloadedUnavailableSetAndNeverQueriesRepository() {
        TimetableOptimizerImpl optimizer = new TimetableOptimizerImpl(
                evaluator, new SchedulerConfig(), availabilityRepository
        );

        StudentClass sc = studentClass(1L);
        Faculty f = faculty(2L);
        Room r = room(3L, RoomType.CLASSROOM);
        Subject s = theorySubject(4L);

        TimetableEntry entry = TimetableEntry.builder()
                .studentClass(sc)
                .faculty(f)
                .room(r)
                .subject(s)
                .day(WorkingDay.MONDAY)
                .periodNumber(6)
                .build();

        // Block periods 1..4 so only period 5 is available.
        Set<String> unavailable = Set.of(
                SchedulerContext.unavailableSlotKey(2L, WorkingDay.MONDAY, 1),
                SchedulerContext.unavailableSlotKey(2L, WorkingDay.MONDAY, 2),
                SchedulerContext.unavailableSlotKey(2L, WorkingDay.MONDAY, 3),
                SchedulerContext.unavailableSlotKey(2L, WorkingDay.MONDAY, 4)
        );

        SchedulerContext context = SchedulerContext.builder()
                .studentClass(sc)
                .unavailableFacultySlots(unavailable)
                .build();

        when(evaluator.evaluate(any())).thenReturn(0);

        optimizer.optimize(List.of(entry), context, new SchedulerState());

        assertEquals(5, entry.getPeriodNumber());
        verify(availabilityRepository, never())
                .existsByFacultyIdAndDayAndPeriodAndAvailableFalse(any(), any(), any());
    }
}
