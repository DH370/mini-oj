package com.example.minioj.judge;

public record CaseRunResult(
        Termination termination,
        boolean oomKilled,
        int exitCode,
        String stdout,
        String stderr,
        long timeMs,
        long memoryKb,
        boolean dockerError) {
}
