package com.example.minioj.judge;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "oj.judge")
public class JudgeProperties {

    private boolean enabled = true;
    private int threads = 2;
    private long pollIntervalMs = 1000;
    private long recoveryIntervalMs = 30000;
    private long heartbeatIntervalMs = 10000;
    private long staleTimeoutMs = 60000;
    private int maxAttempts = 3;
    private String dockerBin = "docker";
    private String workDir = "./data/judge";
    private int compileTimeoutSeconds = 15;
    private long outputLimitBytes = 1048576;
    private int compileOutputLimitChars = 16384;
    private long runTerminationGraceMs = 5000;
    private int submissionRatePerMinute = 60;
    private int maxQueuedPerUser = 50;

    public int getSubmissionRatePerMinute() {
        return submissionRatePerMinute;
    }

    public void setSubmissionRatePerMinute(int submissionRatePerMinute) {
        this.submissionRatePerMinute = submissionRatePerMinute;
    }

    public int getMaxQueuedPerUser() {
        return maxQueuedPerUser;
    }

    public void setMaxQueuedPerUser(int maxQueuedPerUser) {
        this.maxQueuedPerUser = maxQueuedPerUser;
    }


    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getThreads() {
        return threads;
    }

    public void setThreads(int threads) {
        this.threads = threads;
    }

    public long getPollIntervalMs() {
        return pollIntervalMs;
    }

    public void setPollIntervalMs(long pollIntervalMs) {
        this.pollIntervalMs = pollIntervalMs;
    }

    public long getRecoveryIntervalMs() {
        return recoveryIntervalMs;
    }

    public void setRecoveryIntervalMs(long recoveryIntervalMs) {
        this.recoveryIntervalMs = recoveryIntervalMs;
    }

    public long getHeartbeatIntervalMs() {
        return heartbeatIntervalMs;
    }

    public void setHeartbeatIntervalMs(long heartbeatIntervalMs) {
        this.heartbeatIntervalMs = heartbeatIntervalMs;
    }

    public long getStaleTimeoutMs() {
        return staleTimeoutMs;
    }

    public void setStaleTimeoutMs(long staleTimeoutMs) {
        this.staleTimeoutMs = staleTimeoutMs;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    public String getDockerBin() {
        return dockerBin;
    }

    public void setDockerBin(String dockerBin) {
        this.dockerBin = dockerBin;
    }

    public String getWorkDir() {
        return workDir;
    }

    public void setWorkDir(String workDir) {
        this.workDir = workDir;
    }

    public int getCompileTimeoutSeconds() {
        return compileTimeoutSeconds;
    }

    public void setCompileTimeoutSeconds(int compileTimeoutSeconds) {
        this.compileTimeoutSeconds = compileTimeoutSeconds;
    }

    public long getOutputLimitBytes() {
        return outputLimitBytes;
    }

    public void setOutputLimitBytes(long outputLimitBytes) {
        this.outputLimitBytes = outputLimitBytes;
    }

    public int getCompileOutputLimitChars() {
        return compileOutputLimitChars;
    }

    public void setCompileOutputLimitChars(int compileOutputLimitChars) {
        this.compileOutputLimitChars = compileOutputLimitChars;
    }

    public long getRunTerminationGraceMs() {
        return runTerminationGraceMs;
    }

    public void setRunTerminationGraceMs(long runTerminationGraceMs) {
        this.runTerminationGraceMs = runTerminationGraceMs;
    }
}
