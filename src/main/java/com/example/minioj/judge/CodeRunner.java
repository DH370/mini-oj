package com.example.minioj.judge;

public interface CodeRunner {

    CompileResult compile(long submissionId, String judgeToken, Language language, String sourceCode);

    CaseRunResult run(long submissionId, String judgeToken, Language language,
                      int timeLimitMs, int memoryLimitMb, int caseNo, String input);

    void cleanup(long submissionId, String judgeToken);
}
