package com.smartsched.scheduler.job;

import com.smartsched.auth.entity.User;
import com.smartsched.common.enums.Role;
import com.smartsched.common.exception.BusinessException;
import com.smartsched.common.exception.ResourceNotFoundException;
import com.smartsched.scheduler.dto.GenerateTimetableRequest;
import com.smartsched.security.service.CurrentUserService;
import com.smartsched.studentclass.entity.StudentClass;
import com.smartsched.studentclass.repository.StudentClassRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class TimetableJobService {

    private final TimetableJobRegistry jobRegistry;
    private final TimetableJobRunner jobRunner;
    private final StudentClassRepository studentClassRepository;
    private final CurrentUserService currentUserService;

    public TimetableJob start(GenerateTimetableRequest request) {
        StudentClass studentClass = studentClassRepository
                .findById(request.getStudentClassId())
                .orElseThrow(() -> new ResourceNotFoundException("Class Not Found"));

        User currentUser = currentUserService.getCurrentUser();
        validateDepartmentAccess(currentUser, studentClass);

        TimetableJob job = jobRegistry.create(
                request.getAcademicYearId(),
                request.getStudentClassId(),
                currentUser.getUsername()
        );

        try {
            jobRunner.run(job.getJobId());
        } catch (TaskRejectedException ex) {
            String message = "Scheduler is currently busy. Please wait a moment and try again.";
            jobRegistry.markFailed(job.getJobId(), message);
            throw new BusinessException(message);
        } catch (RuntimeException ex) {
            jobRegistry.markFailed(
                    job.getJobId(),
                    "Unable to start timetable generation job. Please try again."
            );
            throw ex;
        }

        return job;
    }

    public TimetableJob getJob(String jobId) {
        TimetableJob job = jobRegistry.get(jobId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Timetable generation job not found: " + jobId
                ));

        User currentUser = currentUserService.getCurrentUser();
        boolean isOwner = currentUser.getUsername() != null
                && currentUser.getUsername().equals(job.getRequestedBy());
        boolean isPrincipal = currentUser.getRole() == Role.PRINCIPAL;

        if (!isOwner && !isPrincipal) {
            throw new AccessDeniedException(
                    "You are not allowed to access this timetable generation job."
            );
        }

        return job;
    }

    private void validateDepartmentAccess(User currentUser, StudentClass studentClass) {
        if (currentUser.getRole() == Role.ADMIN) {
            if (currentUser.getBranch() == null) {
                throw new AccessDeniedException("Admin has no branch assigned.");
            }
            if (!currentUser.getBranch().getId().equals(studentClass.getBranch().getId())) {
                throw new AccessDeniedException(
                        "You are not allowed to access another department timetable."
                );
            }
        }
    }
}
