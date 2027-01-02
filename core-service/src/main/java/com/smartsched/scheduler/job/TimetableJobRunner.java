package com.smartsched.scheduler.job;

import com.smartsched.common.exception.BadRequestException;
import com.smartsched.common.exception.BusinessException;
import com.smartsched.common.exception.ConflictException;
import com.smartsched.common.exception.ResourceNotFoundException;
import com.smartsched.scheduler.dto.GenerateTimetableRequest;
import com.smartsched.scheduler.dto.TimetableGenerationResponse;
import com.smartsched.scheduler.service.SchedulerService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Separate Spring bean from TimetableJobService so that @Async is applied
 * via Spring's proxy instead of being bypassed by self-invocation.
 *
 * Intentionally NOT @Transactional: SchedulerService.generateTimetable
 * already owns the transaction boundary and pessimistic row lock.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TimetableJobRunner {

    private final TimetableJobRegistry jobRegistry;
    private final SchedulerService schedulerService;

    @Async("schedulerTaskExecutor")
    public void run(String jobId) {
        try {
            Optional<TimetableJob> maybeJob = jobRegistry.get(jobId);
            if (maybeJob.isEmpty()) {
                log.warn("Timetable generation job {} not found in registry", jobId);
                return;
            }

            TimetableJob job = maybeJob.get();
            jobRegistry.markRunning(jobId);

            GenerateTimetableRequest request = new GenerateTimetableRequest();
            request.setAcademicYearId(job.getAcademicYearId());
            request.setStudentClassId(job.getStudentClassId());

            TimetableGenerationResponse response =
                    schedulerService.generateTimetable(request);

            jobRegistry.markCompleted(jobId, response);
        } catch (Exception ex) {
            String message = toUserFriendlyMessage(jobId, ex);
            try {
                jobRegistry.markFailed(jobId, message);
            } catch (Exception registryEx) {
                log.error("Failed to record FAILED status for job {}", jobId, registryEx);
            }
        }
    }

    private String toUserFriendlyMessage(String jobId, Exception ex) {
        if (ex instanceof BusinessException
                || ex instanceof BadRequestException
                || ex instanceof ResourceNotFoundException
                || ex instanceof ConflictException
                || ex instanceof IllegalStateException
                || ex instanceof AccessDeniedException) {
            log.warn("Timetable generation job {} failed: {}", jobId, ex.getMessage());
            if (ex.getMessage() != null && !ex.getMessage().isBlank()) {
                return ex.getMessage();
            }
        } else {
            log.error("Timetable generation job {} failed unexpectedly", jobId, ex);
        }
        return "Timetable generation failed due to an unexpected error. Please try again.";
    }
}
