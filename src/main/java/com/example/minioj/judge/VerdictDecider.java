package com.example.minioj.judge;

public final class VerdictDecider {

    private VerdictDecider() {
    }

    public static Verdict decide(Termination termination, boolean oomKilled, int exitCode,
                                 String stderr, boolean outputMatched, boolean dockerError) {
        if (dockerError) {
            return Verdict.SE;
        }
        if (termination == Termination.OUTPUT_LIMIT) {
            return Verdict.OLE;
        }
        if (termination == Termination.TIMEOUT) {
            return Verdict.TLE;
        }
        String err = stderr == null ? "" : stderr;
        if (oomKilled || (exitCode != 0
                && (exitCode == 137 || err.contains("OutOfMemoryError") || err.contains("MemoryError")))) {
            return Verdict.MLE;
        }
        if (exitCode != 0) {
            return Verdict.RE;
        }
        return outputMatched ? Verdict.AC : Verdict.WA;
    }
}
