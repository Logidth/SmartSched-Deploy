package com.smartsched.scheduler.job;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class TimetableJobStartResponse {

    private String jobId;

    private JobStatus status;
}
