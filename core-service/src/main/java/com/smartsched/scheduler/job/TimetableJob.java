package com.smartsched.scheduler.job;

import com.smartsched.scheduler.dto.TimetableGenerationResponse;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class TimetableJob {

    private String jobId;

    private Long academicYearId;

    private Long studentClassId;

    private String requestedBy;

    private JobStatus status;

    private LocalDateTime createdAt;

    private LocalDateTime startedAt;

    private LocalDateTime finishedAt;

    private TimetableGenerationResponse result;

    private String errorMessage;
}
