package dev.railguard.archiveservice;

import java.util.Map;
import java.util.UUID;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@Configuration
class ArchiveBatchConfig {
    @Bean
    Job nightlyArchive(JobRepository repository, ArchiveObjects objects) {
        var step = new StepBuilder("validate-and-archive", repository)
                .tasklet((contribution, context) -> {
                    int total = 0;
                    ArchiveObjects.Transfer batch;
                    do {
                        batch = objects.transfer();
                        total += batch.rows();
                    } while (batch.rows() > 0);
                    String result = total == 0 ? batch.summary()
                            : "Archived and validated " + total + " rows. " + batch.summary();
                    contribution.getStepExecution().getJobExecution().getExecutionContext().putString("result", result);
                    return RepeatStatus.FINISHED;
                }, new org.springframework.batch.support.transaction.ResourcelessTransactionManager()).build();
        return new JobBuilder("nightly-archive", repository).start(step).build();
    }
}

@RestController
class ArchiveJob {
    private final JobLauncher launcher;
    private final Job nightlyArchive;
    private final ArchiveStore store;

    ArchiveJob(JobLauncher launcher, Job nightlyArchive, ArchiveStore store) {
        this.launcher = launcher;
        this.nightlyArchive = nightlyArchive;
        this.store = store;
    }

    @Scheduled(cron = "${railguard.archive.cron:0 0 1 * * *}", zone = "UTC")
    void scheduled() throws Exception { run(); }

    @Scheduled(fixedDelayString = "${railguard.archive.retry-delay-ms:300000}", initialDelay = 300000)
    void retryPendingReceipt() throws Exception {
        if (store.hasStagedBatch()) run();
    }

    @PostMapping("/internal/archive/run")
    synchronized Map<String, Object> run() throws Exception {
        var result = launcher.run(nightlyArchive, new JobParametersBuilder().addString("run", UUID.randomUUID().toString())
                .toJobParameters());
        return Map.of("status", result.getStatus().toString(), "result",
                result.getExecutionContext().getString("result", "See archive-service logs"), "jobId", result.getId());
    }
}
