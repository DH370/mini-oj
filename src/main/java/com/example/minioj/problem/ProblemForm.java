package com.example.minioj.problem;

public class ProblemForm {

    private String title;
    private String description;
    private Difficulty difficulty;
    private Integer timeLimitMs;
    private Integer memoryLimitMb;
    private Boolean isPublic;
    private String firstInput;
    private String firstExpectedOutput;
    private Boolean firstIsSample;

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Difficulty getDifficulty() {
        return difficulty;
    }

    public void setDifficulty(Difficulty difficulty) {
        this.difficulty = difficulty;
    }

    public Integer getTimeLimitMs() {
        return timeLimitMs;
    }

    public void setTimeLimitMs(Integer timeLimitMs) {
        this.timeLimitMs = timeLimitMs;
    }

    public Integer getMemoryLimitMb() {
        return memoryLimitMb;
    }

    public void setMemoryLimitMb(Integer memoryLimitMb) {
        this.memoryLimitMb = memoryLimitMb;
    }

    public Boolean getIsPublic() {
        return isPublic;
    }

    public void setIsPublic(Boolean isPublic) {
        this.isPublic = isPublic;
    }

    public String getFirstInput() {
        return firstInput;
    }

    public void setFirstInput(String firstInput) {
        this.firstInput = firstInput;
    }

    public String getFirstExpectedOutput() {
        return firstExpectedOutput;
    }

    public void setFirstExpectedOutput(String firstExpectedOutput) {
        this.firstExpectedOutput = firstExpectedOutput;
    }

    public Boolean getFirstIsSample() {
        return firstIsSample;
    }

    public void setFirstIsSample(Boolean firstIsSample) {
        this.firstIsSample = firstIsSample;
    }
}
