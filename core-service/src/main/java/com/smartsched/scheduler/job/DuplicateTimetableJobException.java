package com.smartsched.scheduler.job;

import com.smartsched.common.exception.ConflictException;
import lombok.Getter;

@Getter
public class DuplicateTimetableJobException extends ConflictException {

    private final String existingJobId;
    private final JobStatus existingStatus;

    public DuplicateTimetableJobException(
            String message,
            String existingJobId,
            JobStatus existingStatus
    ) {
        super(message);
        this.existingJobId = existingJobId;
        this.existingStatus = existingStatus;
    }
}
