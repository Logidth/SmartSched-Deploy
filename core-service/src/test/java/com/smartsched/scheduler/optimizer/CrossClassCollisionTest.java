package com.smartsched.scheduler.optimizer;

import com.smartsched.academicyear.entity.AcademicYear;
import com.smartsched.common.enums.RoomType;
import com.smartsched.common.enums.Status;
import com.smartsched.curriculumsubject.entity.CurriculumSubject;
import com.smartsched.faculty.entity.Faculty;
import com.smartsched.facultyassignment.entity.FacultyAssignment;
import com.smartsched.facultyassignment.repository.FacultyAssignmentRepository;
import com.smartsched.facultyavailability.repository.FacultyAvailabilityRepository;
import com.smartsched.room.entity.Room;
import com.smartsched.room.repository.RoomRepository;
import com.smartsched.scheduler.algorithm.CandidateGenerator;
import com.smartsched.scheduler.algorithm.ConstraintChecker;
import com.smartsched.scheduler.algorithm.ScheduleScorer;
import com.smartsched.scheduler.config.SchedulerConfig;
import com.smartsched.scheduler.engine.SchedulerContext;
import com.smartsched.scheduler.engine.SchedulerEngineImpl;
import com.smartsched.scheduler.engine.SchedulerState;
import com.smartsched.scheduler.engine.SchedulerValidator;
import com.smartsched.scheduler.engine.TimetableGenerationResult;
import com.smartsched.scheduler.engine.WorkloadBuilder;
import com.smartsched.scheduler.entity.TimetableEntry;
import com.smartsched.scheduler.enums.WorkingDay;
import com.smartsched.studentclass.entity.StudentClass;
import com.smartsched.subject.entity.Subject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CrossClassCollisionTest {

    @Mock
    private FacultyAvailabilityRepository availabilityRepository;

    @Mock
    private FacultyAssignmentRepository facultyAssignmentRepository;

    @Mock
    private RoomRepository roomRepository;

    @Mock
    private SchedulerValidator validator;

    private StudentClass studentClass(Long id, Room preferred) {
        StudentClass sc = new StudentClass();
        sc.setId(id);
        sc.setPreferredRoom(preferred);
        return sc;
    }

    private Faculty faculty(Long id, int maxWeeklyHours) {
        Faculty f = new Faculty();
        f.setId(id);
        f.setName("Faculty " + id);
        f.setMaxWeeklyHours(maxWeeklyHours);
        f.setStatus(Status.ACTIVE);
        return f;
    }

    private Room room(Long id, RoomType type) {
        Room r = new Room();
        r.setId(id);
        r.setRoomNumber("R" + id);
        r.setRoomType(type);
        return r;
    }

    private Subject subject(Long id, String code, int hoursPerWeek, int continuousPeriods, boolean lab) {
        Subject s = new Subject();
        s.setId(id);
        s.setSubjectCode(code);
        s.setSubjectName(code);
        s.setHoursPerWeek(hoursPerWeek);
        s.setTotalHours(hoursPerWeek);
        s.setContinuousPeriods(continuousPeriods);
        s.setRequiresLabRoom(lab);
        return s;
    }

    private FacultyAssignment assignment(StudentClass sc, Subject s, Faculty f) {
        CurriculumSubject cs = new CurriculumSubject();
        cs.setSubject(s);
        cs.setHoursPerWeek(s.getHoursPerWeek());
        FacultyAssignment fa = new FacultyAssignment();
        fa.setStudentClass(sc);
        fa.setCurriculumSubject(cs);
        fa.setFaculty(f);
        return fa;
    }

    private TimetableEntry entry(StudentClass sc, Faculty f, Room r, Subject s, WorkingDay day, int period) {
        return TimetableEntry.builder()
                .studentClass(sc)
                .faculty(f)
                .room(r)
                .subject(s)
                .day(day)
                .periodNumber(period)
                .build();
    }

    private void assertNoBookedSlotViolations(List<TimetableEntry> entries, SchedulerContext context) {
        for (TimetableEntry e : entries) {
            assertFalse(
                    context.isFacultyBookedElsewhere(e.getFaculty().getId(), e.getDay(), e.getPeriodNumber()),
                    () -> "Faculty " + e.getFaculty().getId() + " collided at " + e.getDay() + " P" + e.getPeriodNumber()
            );
            assertFalse(
                    context.isRoomBookedElsewhere(e.getRoom().getId(), e.getDay(), e.getPeriodNumber()),
                    () -> "Room " + e.getRoom().getId() + " collided at " + e.getDay() + " P" + e.getPeriodNumber()
            );
        }
    }

    private void assertNoIntraClassCollisions(List<TimetableEntry> entries) {
        Set<String> classSlots = new HashSet<>();
        Set<String> facultySlots = new HashSet<>();
        Set<String> roomSlots = new HashSet<>();
        for (TimetableEntry e : entries) {
            assertTrue(classSlots.add(SchedulerContext.slotKey(e.getStudentClass().getId(), e.getDay(), e.getPeriodNumber())));
            assertTrue(facultySlots.add(SchedulerContext.slotKey(e.getFaculty().getId(), e.getDay(), e.getPeriodNumber())));
            assertTrue(roomSlots.add(SchedulerContext.slotKey(e.getRoom().getId(), e.getDay(), e.getPeriodNumber())));
        }
    }

    @Test
    void timetableOptimizerRespectsBookedFacultyAndRoomSlots() {
        TimetableOptimizerImpl optimizer = new TimetableOptimizerImpl(
                new TimetableEvaluator(), new SchedulerConfig(), availabilityRepository
        );

        Room r1 = room(10L, RoomType.CLASSROOM);
        Room r2 = room(11L, RoomType.CLASSROOM);
        StudentClass sc = studentClass(1L, r1);
        Faculty f1 = faculty(100L, 30);
        Faculty f2 = faculty(101L, 30);
        Subject s1 = subject(200L, "S1", 3, 1, false);
        Subject s2 = subject(201L, "S2", 3, 1, false);

        // Block early morning slots for f1 and r2 across days so every pass
        // (late-period moveEarlier, across-days, and swap) is tempted to violate them.
        Set<String> bookedFaculty = Set.of(
                SchedulerContext.slotKey(100L, WorkingDay.MONDAY, 1),
                SchedulerContext.slotKey(100L, WorkingDay.MONDAY, 2),
                SchedulerContext.slotKey(100L, WorkingDay.TUESDAY, 1),
                SchedulerContext.slotKey(101L, WorkingDay.MONDAY, 6)
        );
        Set<String> bookedRooms = Set.of(
                SchedulerContext.slotKey(10L, WorkingDay.TUESDAY, 2),
                SchedulerContext.slotKey(11L, WorkingDay.WEDNESDAY, 1)
        );

        SchedulerContext context = SchedulerContext.builder()
                .studentClass(sc)
                .unavailableFacultySlots(Set.of())
                .bookedFacultySlots(bookedFaculty)
                .bookedRoomSlots(bookedRooms)
                .build();

        for (int run = 0; run < 200; run++) {
            List<TimetableEntry> timetable = new ArrayList<>(List.of(
                    entry(sc, f1, r1, s1, WorkingDay.MONDAY, 6),
                    entry(sc, f2, r2, s2, WorkingDay.MONDAY, 2),
                    entry(sc, f1, r1, s1, WorkingDay.THURSDAY, 7),
                    entry(sc, f2, r2, s2, WorkingDay.FRIDAY, 6)
            ));

            optimizer.optimize(timetable, context, new SchedulerState());

            assertNoBookedSlotViolations(timetable, context);
            assertNoIntraClassCollisions(timetable);
        }

        verify(availabilityRepository, never())
                .existsByFacultyIdAndDayAndPeriodAndAvailableFalse(any(), any(), any());
    }

    @Test
    void simulatedAnnealingOptimizerRespectsBookedFacultyAndRoomSlots() {
        SimulatedAnnealingOptimizer optimizer = new SimulatedAnnealingOptimizer(
                new TimetableEvaluator(), new SchedulerConfig(), availabilityRepository
        );

        Room r1 = room(10L, RoomType.CLASSROOM);
        Room r2 = room(11L, RoomType.CLASSROOM);
        StudentClass sc = studentClass(1L, r1);
        Faculty f1 = faculty(100L, 30);
        Faculty f2 = faculty(101L, 30);
        Subject s1 = subject(200L, "S1", 3, 1, false);
        Subject s2 = subject(201L, "S2", 3, 1, false);

        Set<String> bookedFaculty = Set.of(
                SchedulerContext.slotKey(100L, WorkingDay.MONDAY, 1),
                SchedulerContext.slotKey(100L, WorkingDay.TUESDAY, 2),
                SchedulerContext.slotKey(101L, WorkingDay.WEDNESDAY, 1)
        );
        Set<String> bookedRooms = Set.of(
                SchedulerContext.slotKey(10L, WorkingDay.MONDAY, 2),
                SchedulerContext.slotKey(11L, WorkingDay.THURSDAY, 1)
        );

        SchedulerContext context = SchedulerContext.builder()
                .studentClass(sc)
                .unavailableFacultySlots(Set.of())
                .bookedFacultySlots(bookedFaculty)
                .bookedRoomSlots(bookedRooms)
                .build();

        for (int run = 0; run < 200; run++) {
            List<TimetableEntry> timetable = new ArrayList<>(List.of(
                    entry(sc, f1, r1, s1, WorkingDay.MONDAY, 6),
                    entry(sc, f2, r2, s2, WorkingDay.MONDAY, 3),
                    entry(sc, f1, r1, s1, WorkingDay.THURSDAY, 5),
                    entry(sc, f2, r2, s2, WorkingDay.FRIDAY, 4)
            ));

            optimizer.optimize(timetable, context);

            assertNoBookedSlotViolations(timetable, context);
            assertNoIntraClassCollisions(timetable);
        }

        verify(availabilityRepository, never())
                .existsByFacultyIdAndDayAndPeriodAndAvailableFalse(any(), any(), any());
    }

    @Test
    void engineSafetyNetRestoresSnapshotWhenOptimizerIntroducesConflict() {
        SchedulerConfig config = new SchedulerConfig();
        ConstraintChecker checker = new ConstraintChecker(availabilityRepository, validator);
        CandidateGenerator candidateGenerator = new CandidateGenerator(
                checker, roomRepository, config, new ScheduleScorer()
        );
        TimetableOptimizer brokenOptimizer = mock(TimetableOptimizer.class);
        SchedulerEngineImpl engine = new SchedulerEngineImpl(
                candidateGenerator,
                new WorkloadBuilder(),
                brokenOptimizer,
                facultyAssignmentRepository
        );

        Room r1 = room(10L, RoomType.CLASSROOM);
        StudentClass sc = studentClass(1L, r1);
        Faculty f1 = faculty(100L, 30);
        Subject s1 = subject(200L, "S1", 2, 1, false);
        AcademicYear ay = new AcademicYear();
        ay.setId(1L);
        FacultyAssignment fa = assignment(sc, s1, f1);

        when(facultyAssignmentRepository.findByCurriculumSubject(any()))
                .thenReturn(List.of(fa));

        Set<String> bookedFaculty = Set.of(
                SchedulerContext.slotKey(100L, WorkingDay.MONDAY, 1)
        );
        SchedulerContext context = SchedulerContext.builder()
                .studentClass(sc)
                .academicYear(ay)
                .assignments(List.of(fa))
                .rooms(List.of(r1))
                .unavailableFacultySlots(Set.of())
                .bookedFacultySlots(bookedFaculty)
                .bookedRoomSlots(Set.of())
                .workingDays(5)
                .periodsPerDay(7)
                .build();

        // Force optimizer to move the first entry into a slot booked by another class.
        doAnswer(invocation -> {
            List<TimetableEntry> entries = invocation.getArgument(0);
            entries.get(0).setDay(WorkingDay.MONDAY);
            entries.get(0).setPeriodNumber(1);
            return null;
        }).when(brokenOptimizer).optimize(any(), any(), any());

        TimetableGenerationResult result = engine.generate(context, new SchedulerState());

        assertEquals(2, result.getEntries().size());
        assertNoBookedSlotViolations(result.getEntries(), context);
        assertNoIntraClassCollisions(result.getEntries());
    }

    @Test
    void sequentialGenerationForTwoClassesSharingFacultyAndRoomsHasZeroCrossClassCollisions() {
        SchedulerConfig config = new SchedulerConfig();
        ConstraintChecker checker = new ConstraintChecker(availabilityRepository, validator);
        CandidateGenerator candidateGenerator = new CandidateGenerator(
                checker, roomRepository, config, new ScheduleScorer()
        );
        TimetableOptimizerImpl optimizer = new TimetableOptimizerImpl(
                new TimetableEvaluator(), config, availabilityRepository
        );
        SchedulerEngineImpl engine = new SchedulerEngineImpl(
                candidateGenerator,
                new WorkloadBuilder(),
                optimizer,
                facultyAssignmentRepository
        );

        AcademicYear ay = new AcademicYear();
        ay.setId(1L);

        Room r1 = room(10L, RoomType.CLASSROOM);
        Room r2 = room(11L, RoomType.CLASSROOM);
        Room lab1 = room(20L, RoomType.LAB);
        List<Room> rooms = List.of(r1, r2, lab1);

        StudentClass classA = studentClass(1L, r1);
        StudentClass classB = studentClass(2L, r1); // Shares preferred room too!

        Faculty f1 = faculty(100L, 35);
        Faculty f2 = faculty(101L, 35);
        Faculty f3 = faculty(102L, 35);

        Subject s1 = subject(201L, "MATH", 4, 1, false);
        Subject s2 = subject(202L, "PHY", 4, 1, false);
        Subject s3 = subject(203L, "CS", 4, 1, false);
        Subject lab = subject(204L, "LAB", 2, 2, true);

        List<FacultyAssignment> assignmentsA = List.of(
                assignment(classA, s1, f1),
                assignment(classA, s2, f2),
                assignment(classA, s3, f3),
                assignment(classA, lab, f3)
        );
        List<FacultyAssignment> assignmentsB = List.of(
                assignment(classB, s1, f1),
                assignment(classB, s2, f2),
                assignment(classB, s3, f3),
                assignment(classB, lab, f3)
        );

        when(facultyAssignmentRepository.findByCurriculumSubject(any()))
                .thenReturn(List.of());

        for (int run = 0; run < 100; run++) {
            // Generate class A
            SchedulerContext contextA = SchedulerContext.builder()
                    .studentClass(classA)
                    .academicYear(ay)
                    .assignments(assignmentsA)
                    .rooms(rooms)
                    .unavailableFacultySlots(Set.of())
                    .bookedFacultySlots(Set.of())
                    .bookedRoomSlots(Set.of())
                    .workingDays(5)
                    .periodsPerDay(7)
                    .build();

            SchedulerState stateA = new SchedulerState();
            TimetableGenerationResult resultA = engine.generate(contextA, stateA);
            List<TimetableEntry> entriesA = resultA.getEntries();
            assertFalse(entriesA.isEmpty());
            assertNoIntraClassCollisions(entriesA);

            // Feed class A as existing bookings for class B
            Set<String> bookedFaculty = entriesA.stream()
                    .map(e -> SchedulerContext.slotKey(e.getFaculty().getId(), e.getDay(), e.getPeriodNumber()))
                    .collect(Collectors.toUnmodifiableSet());
            Set<String> bookedRooms = entriesA.stream()
                    .map(e -> SchedulerContext.slotKey(e.getRoom().getId(), e.getDay(), e.getPeriodNumber()))
                    .collect(Collectors.toUnmodifiableSet());

            SchedulerContext contextB = SchedulerContext.builder()
                    .studentClass(classB)
                    .academicYear(ay)
                    .assignments(assignmentsB)
                    .rooms(rooms)
                    .unavailableFacultySlots(Set.of())
                    .bookedFacultySlots(bookedFaculty)
                    .bookedRoomSlots(bookedRooms)
                    .workingDays(5)
                    .periodsPerDay(7)
                    .build();

            SchedulerState stateB = new SchedulerState();
            stateB.loadExisting(entriesA);

            TimetableGenerationResult resultB = engine.generate(contextB, stateB);
            List<TimetableEntry> entriesB = resultB.getEntries();
            assertFalse(entriesB.isEmpty());
            assertNoIntraClassCollisions(entriesB);
            assertNoBookedSlotViolations(entriesB, contextB);
        }

        verify(availabilityRepository, never())
                .existsByFacultyIdAndDayAndPeriodAndAvailableFalse(any(), any(), any());
        verifyNoInteractions(roomRepository);
    }
}
