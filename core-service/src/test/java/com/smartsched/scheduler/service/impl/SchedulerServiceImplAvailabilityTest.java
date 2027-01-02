package com.smartsched.scheduler.service.impl;

import com.smartsched.academicyear.entity.AcademicYear;
import com.smartsched.academicyear.repository.AcademicYearRepository;
import com.smartsched.auth.entity.User;
import com.smartsched.auth.repository.UserRepository;
import com.smartsched.branch.entity.Branch;
import com.smartsched.common.enums.Role;
import com.smartsched.common.enums.RoomType;
import com.smartsched.curriculumsubject.repository.CurriculumSubjectRepository;
import com.smartsched.faculty.entity.Faculty;
import com.smartsched.faculty.repository.FacultyRepository;
import com.smartsched.facultyassignment.entity.FacultyAssignment;
import com.smartsched.facultyassignment.repository.FacultyAssignmentRepository;
import com.smartsched.facultyavailability.entity.FacultyAvailability;
import com.smartsched.facultyavailability.repository.FacultyAvailabilityRepository;
import com.smartsched.leave.repository.LeaveRequestRepository;
import com.smartsched.notification.service.NotificationService;
import com.smartsched.room.entity.Room;
import com.smartsched.room.repository.RoomRepository;
import com.smartsched.scheduler.algorithm.CandidateGenerator;
import com.smartsched.scheduler.algorithm.ConstraintChecker;
import com.smartsched.scheduler.dto.GenerateTimetableRequest;
import com.smartsched.scheduler.dto.TimetableGenerationResponse;
import com.smartsched.scheduler.engine.SchedulerContext;
import com.smartsched.scheduler.engine.SchedulerEngine;
import com.smartsched.scheduler.engine.SchedulerState;
import com.smartsched.scheduler.engine.TimetableGenerationResult;
import com.smartsched.scheduler.entity.TimetableEntry;
import com.smartsched.scheduler.enums.WorkingDay;
import com.smartsched.scheduler.repository.TimetableEntryRepository;
import com.smartsched.security.service.CurrentUserService;
import com.smartsched.studentclass.entity.StudentClass;
import com.smartsched.studentclass.repository.StudentClassRepository;
import com.smartsched.subject.entity.Subject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SchedulerServiceImplAvailabilityTest {

    @Mock private SchedulerEngine schedulerEngine;
    @Mock private FacultyAssignmentRepository facultyAssignmentRepository;
    @Mock private FacultyAvailabilityRepository facultyAvailabilityRepository;
    @Mock private RoomRepository roomRepository;
    @Mock private TimetableEntryRepository timetableRepository;
    @Mock private LeaveRequestRepository leaveRequestRepository;
    @Mock private StudentClassRepository studentClassRepository;
    @Mock private AcademicYearRepository academicYearRepository;
    @Mock private CurrentUserService currentUserService;
    @Mock private ConstraintChecker constraintChecker;
    @Mock private FacultyRepository facultyRepository;
    @Mock private CandidateGenerator candidateGenerator;
    @Mock private CurriculumSubjectRepository curriculumSubjectRepository;
    @Mock private UserRepository userRepository;
    @Mock private NotificationService notificationService;

    @InjectMocks
    private SchedulerServiceImpl schedulerService;

    @Test
    void generateTimetableQueriesAvailabilityAndRoomsOnce() {
        Branch branch = new Branch();
        branch.setId(1L);
        branch.setName("CSE");

        AcademicYear ay = new AcademicYear();
        ay.setId(10L);
        ay.setName("2026-27");

        StudentClass sc = new StudentClass();
        sc.setId(20L);
        sc.setBranch(branch);
        sc.setAcademicYear(ay);
        sc.setYear(1);
        sc.setSemester(1);
        sc.setSection("A");

        User principal = new User();
        principal.setRole(Role.PRINCIPAL);

        Faculty f = new Faculty();
        f.setId(30L);
        f.setName("Prof X");

        Room r = new Room();
        r.setId(40L);
        r.setRoomNumber("101");
        r.setRoomType(RoomType.CLASSROOM);

        Subject s = new Subject();
        s.setId(50L);
        s.setSubjectName("Maths");

        FacultyAssignment assignment = new FacultyAssignment();
        assignment.setFaculty(f);

        FacultyAvailability unavail = FacultyAvailability.builder()
                .faculty(f)
                .day(WorkingDay.MONDAY)
                .period(1)
                .available(false)
                .build();

        // Row with null day should be safely ignored (matches SQL equality).
        FacultyAvailability incomplete = FacultyAvailability.builder()
                .faculty(f)
                .day(null)
                .period(2)
                .available(false)
                .build();

        TimetableEntry entry = TimetableEntry.builder()
                .id(100L)
                .studentClass(sc)
                .academicYear(ay)
                .faculty(f)
                .room(r)
                .subject(s)
                .day(WorkingDay.MONDAY)
                .periodNumber(2)
                .approved(false)
                .build();

        TimetableGenerationResult engineResult = new TimetableGenerationResult();
        engineResult.addEntries(List.of(entry));

        when(studentClassRepository.findById(20L)).thenReturn(Optional.of(sc));
        when(studentClassRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(sc));
        when(academicYearRepository.findById(10L)).thenReturn(Optional.of(ay));
        when(currentUserService.getCurrentUser()).thenReturn(principal);
        when(timetableRepository.findByStudentClassAndAcademicYear(sc, ay)).thenReturn(List.of());
        when(facultyAssignmentRepository.findByStudentClass(sc)).thenReturn(List.of(assignment));
        when(facultyAvailabilityRepository.findByAvailableFalse()).thenReturn(List.of(unavail, incomplete));
        when(roomRepository.findAll()).thenReturn(List.of(r));
        when(timetableRepository.findByAcademicYear(ay)).thenReturn(List.of());
        when(schedulerEngine.generate(any(SchedulerContext.class), any(SchedulerState.class)))
                .thenReturn(engineResult);

        GenerateTimetableRequest request = new GenerateTimetableRequest();
        request.setAcademicYearId(10L);
        request.setStudentClassId(20L);

        TimetableGenerationResponse response = schedulerService.generateTimetable(request);

        assertEquals(1, response.getEntries().size());
        verify(facultyAvailabilityRepository, times(1)).findByAvailableFalse();
        verify(facultyAvailabilityRepository, never())
                .existsByFacultyIdAndDayAndPeriodAndAvailableFalse(any(), any(), any());
        verify(roomRepository, times(1)).findAll();

        ArgumentCaptor<SchedulerContext> contextCaptor =
                ArgumentCaptor.forClass(SchedulerContext.class);
        verify(schedulerEngine).generate(contextCaptor.capture(), any(SchedulerState.class));
        SchedulerContext passed = contextCaptor.getValue();
        assertTrue(passed.isFacultyUnavailable(30L, WorkingDay.MONDAY, 1));
        assertFalse(passed.isFacultyUnavailable(30L, WorkingDay.MONDAY, 2));
        assertEquals(1, passed.getUnavailableFacultySlots().size());
    }
}
