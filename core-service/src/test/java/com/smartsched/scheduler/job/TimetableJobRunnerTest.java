package com.smartsched.scheduler.job;

import com.smartsched.scheduler.dto.GenerateTimetableRequest;
import com.smartsched.scheduler.dto.TimetableGenerationResponse;
import com.smartsched.scheduler.exception.TimetableGenerationException;
import com.smartsched.scheduler.service.SchedulerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TimetableJobRunnerTest {

    @Mock
    private SchedulerService schedulerService;

    private TimetableJobRegistry registry;
    private TimetableJobRunner runner;

    @BeforeEach
    void setUp() {
        registry = new TimetableJobRegistry();
        runner = new TimetableJobRunner(registry, schedulerService);
    }

    @Test
    void runMarksJobCompletedWithResultOnSuccess() {
        TimetableJob job = registry.create(2L, 20L, "admin1");
        TimetableGenerationResponse expected = TimetableGenerationResponse.builder()
                .entries(List.of())
                .failures(List.of())
                .build();

        when(schedulerService.generateTimetable(any(GenerateTimetableRequest.class)))
                .thenReturn(expected);

        runner.run(job.getJobId());

        ArgumentCaptor<GenerateTimetableRequest> captor =
                ArgumentCaptor.forClass(GenerateTimetableRequest.class);
        verify(schedulerService).generateTimetable(captor.capture());
        assertEquals(2L, captor.getValue().getAcademicYearId());
        assertEquals(20L, captor.getValue().getStudentClassId());

        TimetableJob completed = registry.get(job.getJobId()).orElseThrow();
        assertEquals(JobStatus.COMPLETED, completed.getStatus());
        assertNotNull(completed.getStartedAt());
        assertNotNull(completed.getFinishedAt());
        assertEquals(expected, completed.getResult());
        assertNull(completed.getErrorMessage());
    }

    @Test
    void runMarksJobFailedWithDomainMessageAndDoesNotThrow() {
        TimetableJob job = registry.create(2L, 20L, "admin1");

        when(schedulerService.generateTimetable(any(GenerateTimetableRequest.class)))
                .thenThrow(new TimetableGenerationException(
                        "Timetable generation already in progress.",
                        List.of()
                ));

        assertDoesNotThrow(() -> runner.run(job.getJobId()));

        TimetableJob failed = registry.get(job.getJobId()).orElseThrow();
        assertEquals(JobStatus.FAILED, failed.getStatus());
        assertNotNull(failed.getStartedAt());
        assertNotNull(failed.getFinishedAt());
        assertNull(failed.getResult());
        assertEquals("Timetable generation already in progress.", failed.getErrorMessage());
    }

    @Test
    void runMarksJobFailedWithFriendlyMessageOnUnexpectedException() {
        TimetableJob job = registry.create(2L, 20L, "admin1");

        when(schedulerService.generateTimetable(any(GenerateTimetableRequest.class)))
                .thenThrow(new RuntimeException("Low-level DB boom"));

        assertDoesNotThrow(() -> runner.run(job.getJobId()));

        TimetableJob failed = registry.get(job.getJobId()).orElseThrow();
        assertEquals(JobStatus.FAILED, failed.getStatus());
        assertEquals(
                "Timetable generation failed due to an unexpected error. Please try again.",
                failed.getErrorMessage()
        );
    }

    @Test
    void runIgnoresMissingJobId() {
        assertDoesNotThrow(() -> runner.run("missing-id"));
        verifyNoInteractions(schedulerService);
    }

    @Test
    void runMarksJobFailedAndReleasesSlotOnOutOfMemoryError() {
        TimetableJob job = registry.create(2L, 20L, "admin1");

        when(schedulerService.generateTimetable(any(GenerateTimetableRequest.class)))
                .thenThrow(new OutOfMemoryError("Java heap space"));

        assertThrows(OutOfMemoryError.class, () -> runner.run(job.getJobId()));

        TimetableJob failed = registry.get(job.getJobId()).orElseThrow();
        assertEquals(JobStatus.FAILED, failed.getStatus());
        assertNotNull(failed.getFinishedAt());
        assertTrue(failed.getErrorMessage().contains("OutOfMemoryError"));

        // Active slot must be released so a retry can be created.
        TimetableJob retry = registry.create(2L, 20L, "admin1");
        assertNotEquals(job.getJobId(), retry.getJobId());
        assertEquals(JobStatus.QUEUED, retry.getStatus());

        // Late markCompleted on the already-failed job must be ignored.
        TimetableGenerationResponse lateResult = TimetableGenerationResponse.builder()
                .entries(List.of())
                .failures(List.of())
                .build();
        TimetableJob stillFailed =
                registry.markCompleted(job.getJobId(), lateResult).orElseThrow();
        assertEquals(JobStatus.FAILED, stillFailed.getStatus());
        assertNull(stillFailed.getResult());
    }
}
