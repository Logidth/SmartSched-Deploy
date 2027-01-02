package com.smartsched.scheduler.job;

import com.smartsched.scheduler.dto.TimetableGenerationResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * In-memory registry of asynchronous timetable generation jobs.
 *
 * NOTE: This registry is intentionally in-memory only — all job records
 * are lost on application restart, and active-job deduplication only
 * works for a single core-service instance. A database-backed registry
 * is the planned future improvement if multi-instance scaling or job
 * durability across restarts is needed.
 */
@Slf4j
@Component
public class TimetableJobRegistry {

    static final Duration FINISHED_JOB_RETENTION = Duration.ofHours(1);
    static final Duration MAX_ACTIVE_DURATION = Duration.ofMinutes(15);

    private final ConcurrentHashMap<String, TimetableJob> jobs =
            new ConcurrentHashMap<>();

    private final ConcurrentHashMap<String, String> activeJobByKey =
            new ConcurrentHashMap<>();

    public TimetableJob create(Long academicYearId, Long studentClassId, String requestedBy) {
        return create(academicYearId, studentClassId, requestedBy, LocalDateTime.now());
    }

    TimetableJob create(
            Long academicYearId,
            Long studentClassId,
            String requestedBy,
            LocalDateTime now
    ) {
        cleanupExpired(now);

        String key = buildKey(academicYearId, studentClassId);
        String newJobId = UUID.randomUUID().toString();
        AtomicReference<TimetableJob> conflictRef = new AtomicReference<>();
        AtomicReference<TimetableJob> createdRef = new AtomicReference<>();

        activeJobByKey.compute(key, (k, existingJobId) -> {
            if (existingJobId != null) {
                TimetableJob existing = jobs.get(existingJobId);
                if (existing != null && isActive(existing.getStatus())) {
                    if (isStale(existing, now)) {
                        expireJobInPlace(existingJobId, now);
                    } else {
                        conflictRef.set(copy(existing));
                        return existingJobId;
                    }
                }
            }

            TimetableJob newJob = TimetableJob.builder()
                    .jobId(newJobId)
                    .academicYearId(academicYearId)
                    .studentClassId(studentClassId)
                    .requestedBy(requestedBy)
                    .status(JobStatus.QUEUED)
                    .createdAt(now)
                    .build();

            jobs.put(newJobId, newJob);
            createdRef.set(copy(newJob));
            return newJobId;
        });

        TimetableJob conflict = conflictRef.get();
        if (conflict != null) {
            throw new DuplicateTimetableJobException(
                    "Timetable generation is already in progress for this class.",
                    conflict.getJobId(),
                    conflict.getStatus()
            );
        }

        return createdRef.get();
    }

    public Optional<TimetableJob> get(String jobId) {
        return get(jobId, LocalDateTime.now());
    }

    Optional<TimetableJob> get(String jobId, LocalDateTime now) {
        if (jobId == null) {
            return Optional.empty();
        }
        TimetableJob job = jobs.get(jobId);
        if (job == null) {
            return Optional.empty();
        }
        if (isActive(job.getStatus()) && isStale(job, now)) {
            return update(jobId, current -> {
                log.warn(
                        "Expiring stale timetable generation job {} (status={}, startedAt={}, createdAt={}) after {} minutes",
                        current.getJobId(),
                        current.getStatus(),
                        current.getStartedAt(),
                        current.getCreatedAt(),
                        MAX_ACTIVE_DURATION.toMinutes()
                );
                current.setStatus(JobStatus.FAILED);
                current.setFinishedAt(now);
                current.setErrorMessage(
                        "Timetable generation job timed out after 15 minutes and was cleared."
                );
                current.setResult(null);
            });
        }
        return Optional.of(copy(job));
    }

    public Optional<TimetableJob> update(String jobId, Consumer<TimetableJob> updater) {
        if (jobId == null) {
            return Optional.empty();
        }

        TimetableJob updated = jobs.computeIfPresent(jobId, (id, current) -> {
            // Terminal states are immutable: never overwrite COMPLETED or FAILED.
            if (!isActive(current.getStatus())) {
                return current;
            }

            TimetableJob next = copy(current);
            updater.accept(next);

            if (!isActive(next.getStatus())) {
                String key = buildKey(next.getAcademicYearId(), next.getStudentClassId());
                activeJobByKey.remove(key, id);
            }

            return next;
        });

        return Optional.ofNullable(updated).map(this::copy);
    }

    private void expireJobInPlace(String jobId, LocalDateTime now) {
        jobs.computeIfPresent(jobId, (id, current) -> {
            if (!isActive(current.getStatus())) {
                return current;
            }
            log.warn(
                    "Expiring stale timetable generation job {} (status={}, startedAt={}, createdAt={}) after {} minutes",
                    current.getJobId(),
                    current.getStatus(),
                    current.getStartedAt(),
                    current.getCreatedAt(),
                    MAX_ACTIVE_DURATION.toMinutes()
            );
            TimetableJob next = copy(current);
            next.setStatus(JobStatus.FAILED);
            next.setFinishedAt(now);
            next.setErrorMessage(
                    "Timetable generation job timed out after 15 minutes and was cleared."
            );
            next.setResult(null);
            return next;
        });
    }

    private boolean isStale(TimetableJob job, LocalDateTime now) {
        LocalDateTime referenceTime = job.getStartedAt() != null
                ? job.getStartedAt()
                : job.getCreatedAt();
        return referenceTime != null
                && referenceTime.isBefore(now.minus(MAX_ACTIVE_DURATION));
    }

    public Optional<TimetableJob> markRunning(String jobId) {
        return update(jobId, job -> {
            job.setStatus(JobStatus.RUNNING);
            job.setStartedAt(LocalDateTime.now());
        });
    }

    public Optional<TimetableJob> markCompleted(String jobId, TimetableGenerationResponse result) {
        return update(jobId, job -> {
            job.setStatus(JobStatus.COMPLETED);
            job.setFinishedAt(LocalDateTime.now());
            job.setResult(result);
            job.setErrorMessage(null);
        });
    }

    public Optional<TimetableJob> markFailed(String jobId, String errorMessage) {
        return update(jobId, job -> {
            job.setStatus(JobStatus.FAILED);
            job.setFinishedAt(LocalDateTime.now());
            job.setErrorMessage(errorMessage);
            job.setResult(null);
        });
    }

    public int cleanupExpired() {
        return cleanupExpired(LocalDateTime.now());
    }

    int cleanupExpired(LocalDateTime now) {
        LocalDateTime cutoff = now.minus(FINISHED_JOB_RETENTION);
        int removed = 0;

        Iterator<Map.Entry<String, TimetableJob>> iterator = jobs.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, TimetableJob> entry = iterator.next();
            TimetableJob job = entry.getValue();
            if (job != null
                    && !isActive(job.getStatus())
                    && job.getFinishedAt() != null
                    && job.getFinishedAt().isBefore(cutoff)) {
                if (jobs.remove(entry.getKey(), job)) {
                    String key = buildKey(job.getAcademicYearId(), job.getStudentClassId());
                    activeJobByKey.remove(key, entry.getKey());
                    removed++;
                }
            }
        }

        return removed;
    }

    private boolean isActive(JobStatus status) {
        return status == JobStatus.QUEUED || status == JobStatus.RUNNING;
    }

    private String buildKey(Long academicYearId, Long studentClassId) {
        return academicYearId + ":" + studentClassId;
    }

    private TimetableJob copy(TimetableJob job) {
        return job.toBuilder().build();
    }
}
