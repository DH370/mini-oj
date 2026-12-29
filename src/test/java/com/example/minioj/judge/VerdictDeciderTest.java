package com.example.minioj.judge;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class VerdictDeciderTest {

    @Test
    void completedZeroExitWithMatchingOutputIsAccepted() {
        assertThat(VerdictDecider.decide(Termination.COMPLETED, false, 0, "", true, false))
                .isEqualTo(Verdict.AC);
    }

    @Test
    void completedZeroExitWithDifferentOutputIsWrongAnswer() {
        assertThat(VerdictDecider.decide(Termination.COMPLETED, false, 0, "", false, false))
                .isEqualTo(Verdict.WA);
    }

    @Test
    void timeoutWinsOverOomAndExit137() {
        assertThat(VerdictDecider.decide(Termination.TIMEOUT, true, 137, "", false, false))
                .isEqualTo(Verdict.TLE);
    }

    @Test
    void outputLimitWinsOverTimeoutAndOom() {
        assertThat(VerdictDecider.decide(Termination.OUTPUT_LIMIT, true, 137, "", false, false))
                .isEqualTo(Verdict.OLE);
    }

    @Test
    void oomKilledOrExit137IsMemoryLimitExceeded() {
        assertThat(VerdictDecider.decide(Termination.COMPLETED, true, 137, "", false, false))
                .isEqualTo(Verdict.MLE);
        assertThat(VerdictDecider.decide(Termination.COMPLETED, false, 137, "", false, false))
                .isEqualTo(Verdict.MLE);
    }

    @Test
    void javaOutOfMemoryErrorOnStderrIsMemoryLimitExceeded() {
        assertThat(VerdictDecider.decide(Termination.COMPLETED, false, 1,
                "java.lang.OutOfMemoryError: Java heap space", false, false))
                .isEqualTo(Verdict.MLE);
    }

    @Test
    void stderrMemoryKeywordsWithZeroExitCodeAreNotMle() {
        assertThat(VerdictDecider.decide(Termination.COMPLETED, false, 0,
                "OutOfMemoryError", true, false)).isEqualTo(Verdict.AC);
        assertThat(VerdictDecider.decide(Termination.COMPLETED, false, 0,
                "MemoryError", false, false)).isEqualTo(Verdict.WA);
    }

    @Test
    void pythonMemoryErrorOnStderrIsMemoryLimitExceeded() {
        assertThat(VerdictDecider.decide(Termination.COMPLETED, false, 1, "MemoryError", false, false))
                .isEqualTo(Verdict.MLE);
    }

    @Test
    void nonZeroExitIsRuntimeError() {
        assertThat(VerdictDecider.decide(Termination.COMPLETED, false, 1, "Segmentation fault", false, false))
                .isEqualTo(Verdict.RE);
        assertThat(VerdictDecider.decide(Termination.COMPLETED, false, 1, "", true, false))
                .isEqualTo(Verdict.RE);
    }

    @Test
    void anyDockerErrorIsSystemErrorRegardlessOfOtherInputs() {
        assertThat(VerdictDecider.decide(Termination.COMPLETED, false, 0, "", true, true))
                .isEqualTo(Verdict.SE);
        assertThat(VerdictDecider.decide(Termination.TIMEOUT, true, 137, "", false, true))
                .isEqualTo(Verdict.SE);
        assertThat(VerdictDecider.decide(Termination.OUTPUT_LIMIT, true, 137, "", false, true))
                .isEqualTo(Verdict.SE);
        assertThat(VerdictDecider.decide(Termination.COMPLETED, true, 137,
                "java.lang.OutOfMemoryError: Java heap space", false, true))
                .isEqualTo(Verdict.SE);
    }
}
