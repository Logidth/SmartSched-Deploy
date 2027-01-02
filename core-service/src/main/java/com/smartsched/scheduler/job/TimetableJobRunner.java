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
        long startNs = System.nanoTime();
        boolean terminal = false;
        String finalStatus = "MISSING";

        try {
            Optional<TimetableJob> maybeJob = jobRegistry.get(jobId);
            if (maybeJob.isEmpty()) {
                log.warn("Timetable generation job {} not found in registry", jobId);
                return;
            }

            TimetableJob job = maybeJob.get();
            log.info(
                    "Timetable generation job {} started (class={}, academicYear={})",
                    jobId,
                    job.getStudentClassId(),
                    job.getAcademicYearId()
            );
            jobRegistry.markRunning(jobId);

            GenerateTimetableRequest request = new GenerateTimetableRequest();
            request.setAcademicYearId(job.getAcademicYearId());
            request.setStudentClassId(job.getStudentClassId());

            TimetableGenerationResponse response =
                    schedulerService.generateTimetable(request);

            Optional<TimetableJob> updated = jobRegistry.markCompleted(jobId, response);
            terminal = true;
            finalStatus = updated.map(j -> j.getStatus().name()).orElse("COMPLETED");
        } catch (Throwable ex) {
            String message = ex instanceof Exception e
                    ? toUserFriendlyMessage(jobId, e)
                    : buildErrorMessage(jobId, ex);
            try {
                Optional<TimetableJob> updated = jobRegistry.markFailed(jobId, message);
                terminal = true;
                finalStatus = updated.map(j -> j.getStatus().name()).orElse("FAILED");
            } catch (Throwable registryEx) {
                log.error("Failed to record FAILED status for job {}", jobId, registryEx);
            }
            if (ex instanceof Error err) {
                throw err;
            }
        } finally {
            if (!terminal) {
                try {
                    jobRegistry.markFailed(
                            jobId,
                            "Timetable generation did not complete. Please try again."
                    );
                    finalStatus = "FAILED";
                } catch (Throwable registryEx) {
                    log.error("Failed to finalize job {} in finally block", jobId, registryEx);
                }
            }
            log.info(
                    "Timetable generation job {} finished with status {} in {} ms",
                    jobId,
                    finalStatus,
                    (System.nanoTime() - startNs) / 1_000_000
            );
        }
    }

    private String buildErrorMessage(String jobId, Throwable err) {
        log.error("Timetable generation job {} aborted due to fatal error", jobId, err);
        return "Timetable generation aborted due to a server error ("
                + err.getClass().getSimpleName()
                + "). Please try again.";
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
