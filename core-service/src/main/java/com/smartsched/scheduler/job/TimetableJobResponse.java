package com.smartsched.scheduler.job;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.smartsched.scheduler.dto.TimetableGenerationResponse;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public class TimetableJobResponse {

    private String jobId;

    private JobStatus status;

    private LocalDateTime createdAt;

    private LocalDateTime startedAt;

    private LocalDateTime finishedAt;

    private TimetableGenerationResponse result;

    private String errorMessage;

    public static TimetableJobResponse from(TimetableJob job) {
        return TimetableJobResponse.builder()
                .jobId(job.getJobId())
                .status(job.getStatus())
                .createdAt(job.getCreatedAt())
                .startedAt(job.getStartedAt())
                .finishedAt(job.getFinishedAt())
                .result(job.getStatus() == JobStatus.COMPLETED ? job.getResult() : null)
                .errorMessage(job.getStatus() == JobStatus.FAILED ? job.getErrorMessage() : null)
                .build();
    }
}
