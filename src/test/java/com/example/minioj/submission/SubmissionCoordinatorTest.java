package com.example.minioj.submission;

import com.example.minioj.judge.JudgeProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class SubmissionCoordinatorTest {

    @Mock
    private SubmissionMapper submissionMapper;
    @Mock
    private SubmissionCaseMapper submissionCaseMapper;

    @Test
    void staleRecoveryPassesConfiguredMillisecondsNotTruncatedSeconds() {
        JudgeProperties props = new JudgeProperties();
        props.setStaleTimeoutMs(1500);
        props.setMaxAttempts(3);
        SubmissionCoordinator coordinator = new SubmissionCoordinator(submissionMapper, submissionCaseMapper, props);

        coordinator.recoverStale();

        verify(submissionMapper).failExhaustedStale(3, 1500L);
        verify(submissionMapper).recoverStale(3, 1500L);
    }
}
