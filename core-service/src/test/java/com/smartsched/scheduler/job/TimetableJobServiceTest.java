package com.smartsched.scheduler.job;

import com.smartsched.auth.entity.User;
import com.smartsched.branch.entity.Branch;
import com.smartsched.common.enums.Role;
import com.smartsched.common.exception.BusinessException;
import com.smartsched.common.exception.ResourceNotFoundException;
import com.smartsched.scheduler.dto.GenerateTimetableRequest;
import com.smartsched.security.service.CurrentUserService;
import com.smartsched.studentclass.entity.StudentClass;
import com.smartsched.studentclass.repository.StudentClassRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.security.access.AccessDeniedException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TimetableJobServiceTest {

    @Mock
    private TimetableJobRunner jobRunner;

    @Mock
    private StudentClassRepository studentClassRepository;

    @Mock
    private CurrentUserService currentUserService;

    private TimetableJobRegistry registry;
    private TimetableJobService service;

    @BeforeEach
    void setUp() {
        registry = new TimetableJobRegistry();
        service = new TimetableJobService(
                registry,
                jobRunner,
                studentClassRepository,
                currentUserService
        );
    }

    private StudentClass studentClassInBranch(Long classId, Long branchId) {
        Branch branch = new Branch();
        branch.setId(branchId);
        StudentClass sc = new StudentClass();
        sc.setId(classId);
        sc.setBranch(branch);
        return sc;
    }

    private User user(String username, Role role, Long branchId) {
        User u = new User();
        u.setUsername(username);
        u.setRole(role);
        if (branchId != null) {
            Branch branch = new Branch();
            branch.setId(branchId);
            u.setBranch(branch);
        }
        return u;
    }

    private GenerateTimetableRequest request(Long academicYearId, Long classId) {
        GenerateTimetableRequest req = new GenerateTimetableRequest();
        req.setAcademicYearId(academicYearId);
        req.setStudentClassId(classId);
        return req;
    }

    @Test
    void startRejectsAdminFromAnotherDepartmentBeforeQueueing() {
        when(studentClassRepository.findById(10L))
                .thenReturn(Optional.of(studentClassInBranch(10L, 1L)));
        when(currentUserService.getCurrentUser())
                .thenReturn(user("admin2", Role.ADMIN, 2L));

        assertThrows(AccessDeniedException.class, () -> service.start(request(1L, 10L)));
        verifyNoInteractions(jobRunner);
    }

    @Test
    void startQueuesJobAndInvokesRunnerForAuthorizedAdmin() {
        when(studentClassRepository.findById(10L))
                .thenReturn(Optional.of(studentClassInBranch(10L, 1L)));
        when(currentUserService.getCurrentUser())
                .thenReturn(user("admin1", Role.ADMIN, 1L));

        TimetableJob job = service.start(request(1L, 10L));

        assertEquals(JobStatus.QUEUED, job.getStatus());
        assertEquals("admin1", job.getRequestedBy());
        verify(jobRunner).run(job.getJobId());
    }

    @Test
    void startThrowsDuplicateExceptionWithExistingJobId() {
        when(studentClassRepository.findById(10L))
                .thenReturn(Optional.of(studentClassInBranch(10L, 1L)));
        when(currentUserService.getCurrentUser())
                .thenReturn(user("admin1", Role.ADMIN, 1L));

        TimetableJob first = service.start(request(1L, 10L));

        DuplicateTimetableJobException ex = assertThrows(
                DuplicateTimetableJobException.class,
                () -> service.start(request(1L, 10L))
        );
        assertEquals(first.getJobId(), ex.getExistingJobId());
        assertEquals(JobStatus.QUEUED, ex.getExistingStatus());
    }

    @Test
    void startMarksJobFailedWhenExecutorRejectsTask() {
        when(studentClassRepository.findById(10L))
                .thenReturn(Optional.of(studentClassInBranch(10L, 1L)));
        when(currentUserService.getCurrentUser())
                .thenReturn(user("principal", Role.PRINCIPAL, null));
        doThrow(new TaskRejectedException("Queue full"))
                .when(jobRunner).run(anyString());

        assertThrows(BusinessException.class, () -> service.start(request(1L, 10L)));

        // Active slot must be released so a subsequent retry can be queued.
        doNothing().when(jobRunner).run(anyString());
        TimetableJob retry = service.start(request(1L, 10L));
        assertEquals(JobStatus.QUEUED, retry.getStatus());
    }

    @Test
    void getJobAllowsOwnerAndPrincipalButDeniesOtherAdmin() {
        TimetableJob job = registry.create(1L, 10L, "admin1");

        when(currentUserService.getCurrentUser()).thenReturn(user("admin1", Role.ADMIN, 1L));
        assertEquals(job.getJobId(), service.getJob(job.getJobId()).getJobId());

        when(currentUserService.getCurrentUser()).thenReturn(user("principal", Role.PRINCIPAL, null));
        assertEquals(job.getJobId(), service.getJob(job.getJobId()).getJobId());

        when(currentUserService.getCurrentUser()).thenReturn(user("admin2", Role.ADMIN, 2L));
        assertThrows(AccessDeniedException.class, () -> service.getJob(job.getJobId()));
    }

    @Test
    void getJobThrowsNotFoundForUnknownId() {
        assertThrows(ResourceNotFoundException.class, () -> service.getJob("unknown"));
    }
}
