package com.example.minioj.submission;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.example.minioj.judge.Language;
import com.example.minioj.judge.Verdict;

import java.time.LocalDateTime;

@TableName("submissions")
public class Submission {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long problemId;

    private Long userId;

    private Language language;

    private String sourceCode;

    private SubmissionStatus status;

    private Verdict result;

    private Integer passedCases;

    private Integer totalCases;

    private Integer timeUsedMs;

    private Integer memoryUsedKb;

    private String compileOutput;

    private String judgeToken;

    private LocalDateTime judgeHeartbeatAt;

    private LocalDateTime startedAt;

    private LocalDateTime finishedAt;

    private LocalDateTime createdAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getProblemId() {
        return problemId;
    }

    public void setProblemId(Long problemId) {
        this.problemId = problemId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public Language getLanguage() {
        return language;
    }

    public void setLanguage(Language language) {
        this.language = language;
    }

    public String getSourceCode() {
        return sourceCode;
    }

    public void setSourceCode(String sourceCode) {
        this.sourceCode = sourceCode;
    }

    public SubmissionStatus getStatus() {
        return status;
    }

    public void setStatus(SubmissionStatus status) {
        this.status = status;
    }

    public Verdict getResult() {
        return result;
    }

    public void setResult(Verdict result) {
        this.result = result;
    }

    public Integer getPassedCases() {
        return passedCases;
    }

    public void setPassedCases(Integer passedCases) {
        this.passedCases = passedCases;
    }

    public Integer getTotalCases() {
        return totalCases;
    }

    public void setTotalCases(Integer totalCases) {
        this.totalCases = totalCases;
    }

    public Integer getTimeUsedMs() {
        return timeUsedMs;
    }

    public void setTimeUsedMs(Integer timeUsedMs) {
        this.timeUsedMs = timeUsedMs;
    }

    public Integer getMemoryUsedKb() {
        return memoryUsedKb;
    }

    public void setMemoryUsedKb(Integer memoryUsedKb) {
        this.memoryUsedKb = memoryUsedKb;
    }

    public String getCompileOutput() {
        return compileOutput;
    }

    public void setCompileOutput(String compileOutput) {
        this.compileOutput = compileOutput;
    }

    public String getJudgeToken() {
        return judgeToken;
    }

    public void setJudgeToken(String judgeToken) {
        this.judgeToken = judgeToken;
    }

    public LocalDateTime getJudgeHeartbeatAt() {
        return judgeHeartbeatAt;
    }

    public void setJudgeHeartbeatAt(LocalDateTime judgeHeartbeatAt) {
        this.judgeHeartbeatAt = judgeHeartbeatAt;
    }

    public LocalDateTime getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(LocalDateTime startedAt) {
        this.startedAt = startedAt;
    }

    public LocalDateTime getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(LocalDateTime finishedAt) {
        this.finishedAt = finishedAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
