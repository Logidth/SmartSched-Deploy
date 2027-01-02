package com.smartsched.scheduler.job;

import com.smartsched.scheduler.dto.TimetableGenerationResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TimetableJobRegistryTest {

    private TimetableJobRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new TimetableJobRegistry();
    }

    @Test
    void createReturnsQueuedJobWithUuid() {
        TimetableJob job = registry.create(1L, 10L, "admin1");

        assertNotNull(job.getJobId());
        assertEquals(JobStatus.QUEUED, job.getStatus());
        assertEquals(1L, job.getAcademicYearId());
        assertEquals(10L, job.getStudentClassId());
        assertEquals("admin1", job.getRequestedBy());
        assertNotNull(job.getCreatedAt());
        assertTrue(registry.get(job.getJobId()).isPresent());
    }

    @Test
    void duplicateActiveJobIsRejectedWhileQueuedOrRunning() {
        TimetableJob first = registry.create(1L, 10L, "admin1");

        DuplicateTimetableJobException queuedEx = assertThrows(
                DuplicateTimetableJobException.class,
                () -> registry.create(1L, 10L, "admin2")
        );
        assertEquals(first.getJobId(), queuedEx.getExistingJobId());
        assertEquals(JobStatus.QUEUED, queuedEx.getExistingStatus());

        registry.markRunning(first.getJobId());

        DuplicateTimetableJobException runningEx = assertThrows(
                DuplicateTimetableJobException.class,
                () -> registry.create(1L, 10L, "admin2")
        );
        assertEquals(first.getJobId(), runningEx.getExistingJobId());
        assertEquals(JobStatus.RUNNING, runningEx.getExistingStatus());
    }

    @Test
    void differentClassOrAcademicYearCanRunConcurrently() {
        TimetableJob first = registry.create(1L, 10L, "admin1");
        TimetableJob differentClass = registry.create(1L, 11L, "admin1");
        TimetableJob differentYear = registry.create(2L, 10L, "admin1");

        assertNotEquals(first.getJobId(), differentClass.getJobId());
        assertNotEquals(first.getJobId(), differentYear.getJobId());
    }

    @Test
    void statusTransitionsReleaseActiveSlotAndPopulateFields() {
        TimetableJob first = registry.create(1L, 10L, "admin1");

        TimetableJob running = registry.markRunning(first.getJobId()).orElseThrow();
        assertEquals(JobStatus.RUNNING, running.getStatus());
        assertNotNull(running.getStartedAt());

        TimetableGenerationResponse response = TimetableGenerationResponse.builder()
                .entries(List.of())
                .failures(List.of())
                .build();

        TimetableJob completed = registry.markCompleted(first.getJobId(), response).orElseThrow();
        assertEquals(JobStatus.COMPLETED, completed.getStatus());
        assertNotNull(completed.getFinishedAt());
        assertEquals(response, completed.getResult());
        assertNull(completed.getErrorMessage());

        TimetableJob second = registry.create(1L, 10L, "admin1");
        assertNotEquals(first.getJobId(), second.getJobId());

        TimetableJob failed = registry.markFailed(second.getJobId(), "No faculty").orElseThrow();
        assertEquals(JobStatus.FAILED, failed.getStatus());
        assertNotNull(failed.getFinishedAt());
        assertEquals("No faculty", failed.getErrorMessage());
        assertNull(failed.getResult());

        TimetableJob third = registry.create(1L, 10L, "admin1");
        assertNotEquals(second.getJobId(), third.getJobId());
    }

    @Test
    void cleanupRemovesOnlyFinishedJobsOlderThanOneHour() {
        TimetableJob oldCompleted = registry.create(1L, 1L, "admin1");
        TimetableJob oldFailed = registry.create(1L, 2L, "admin1");
        TimetableJob recentCompleted = registry.create(1L, 3L, "admin1");
        TimetableJob activeJob = registry.create(1L, 4L, "admin1");

        LocalDateTime now = LocalDateTime.now();

        registry.update(oldCompleted.getJobId(), job -> {
            job.setStatus(JobStatus.COMPLETED);
            job.setFinishedAt(now.minusMinutes(61));
        });
        registry.update(oldFailed.getJobId(), job -> {
            job.setStatus(JobStatus.FAILED);
            job.setFinishedAt(now.minusHours(2));
        });
        registry.update(recentCompleted.getJobId(), job -> {
            job.setStatus(JobStatus.COMPLETED);
            job.setFinishedAt(now.minusMinutes(30));
        });

        int removed = registry.cleanupExpired(now);

        assertEquals(2, removed);
        assertTrue(registry.get(oldCompleted.getJobId()).isEmpty());
        assertTrue(registry.get(oldFailed.getJobId()).isEmpty());
        assertTrue(registry.get(recentCompleted.getJobId()).isPresent());
        assertTrue(registry.get(activeJob.getJobId()).isPresent());
    }

    @Test
    void lateMarkCompletedOnFailedJobIsIgnored() {
        TimetableJob job = registry.create(1L, 10L, "admin1");
        registry.markFailed(job.getJobId(), "Timed out");

        TimetableGenerationResponse lateResult = TimetableGenerationResponse.builder()
                .entries(List.of())
                .failures(List.of())
                .build();

        TimetableJob afterLateComplete =
                registry.markCompleted(job.getJobId(), lateResult).orElseThrow();

        assertEquals(JobStatus.FAILED, afterLateComplete.getStatus());
        assertEquals("Timed out", afterLateComplete.getErrorMessage());
        assertNull(afterLateComplete.getResult());
    }

    @Test
    void watchdogExpiresStaleActiveJobOnGetAndReleasesSlot() {
        LocalDateTime createdAt = LocalDateTime.now().minusMinutes(20);
        TimetableJob stale = registry.create(1L, 10L, "admin1", createdAt);

        TimetableJob expired = registry.get(stale.getJobId(), LocalDateTime.now()).orElseThrow();
        assertEquals(JobStatus.FAILED, expired.getStatus());
        assertNotNull(expired.getFinishedAt());
        assertTrue(expired.getErrorMessage().contains("15 minutes"));

        // Slot is released so a fresh job can now be created.
        TimetableJob next = registry.create(1L, 10L, "admin1", LocalDateTime.now());
        assertNotEquals(stale.getJobId(), next.getJobId());
        assertEquals(JobStatus.QUEUED, next.getStatus());
    }

    @Test
    void watchdogExpiresStaleActiveJobOnCreate() {
        LocalDateTime createdAt = LocalDateTime.now().minusMinutes(16);
        TimetableJob stale = registry.create(1L, 10L, "admin1", createdAt);

        TimetableJob replacement = registry.create(1L, 10L, "admin2", LocalDateTime.now());
        assertNotEquals(stale.getJobId(), replacement.getJobId());
        assertEquals(JobStatus.QUEUED, replacement.getStatus());

        TimetableJob oldState = registry.get(stale.getJobId()).orElseThrow();
        assertEquals(JobStatus.FAILED, oldState.getStatus());
        assertTrue(oldState.getErrorMessage().contains("15 minutes"));
    }
}
