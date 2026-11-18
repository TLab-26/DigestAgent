package com.digest.agent;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import com.digest.agent.domain.exception.ScheduleSubmissionException;
import com.digest.agent.domain.exception.SchedulerConfigurationException;


import com.digest.agent.domain.scheduler.SchedulerRunner;
import com.digest.agent.domain.scheduler.SchedulerWorker;
import com.digest.agent.domain.scheduler.SchedulerWorkerConfiguration;
import com.digest.agent.repository.ScheduleRepository;

class SchedulerWorkerTests {
    @Test
    void runsSchedulesInParallelAndPreventsDuplicateSubmissions() throws Exception {
        var executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.initialize();
        var started = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        var caller = Thread.currentThread();
        var runner = mock(SchedulerRunner.class);
        doAnswer(invocation -> {
            assertNotSame(caller, Thread.currentThread());
            started.countDown();
            assertTrue(release.await(5, TimeUnit.SECONDS));
            return null;
        }).when(runner).run(anyLong());
        var worker = new SchedulerWorker(runner, executor, mock(ScheduleRepository.class));
        try {
            assertTrue(worker.submit(1L));
            assertTrue(worker.submit(1L));
            assertTrue(worker.submit(2L));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            verify(runner, times(1)).run(1L);
            verify(runner, times(1)).run(2L);
        } finally {
            release.countDown();
            executor.setWaitForTasksToCompleteOnShutdown(true);
            executor.setAwaitTerminationSeconds(5);
            executor.shutdown();
        }
    }

    @Test
    void rejectionAllowsRetryWithoutRunningInCallerThread() {
        var runner = mock(SchedulerRunner.class);
        var executor = mock(TaskExecutor.class);
        var queued = new AtomicReference<Runnable>();
        doThrow(new RejectedExecutionException()).doAnswer(invocation -> {
            queued.set(invocation.getArgument(0));
            return null;
        }).when(executor).execute(any(Runnable.class));
        var worker = new SchedulerWorker(runner, executor, mock(ScheduleRepository.class));
        assertFalse(worker.submit(1L));
        assertTrue(worker.submit(1L));
        verifyNoInteractions(runner);
        queued.get().run();
        verify(runner).run(1L);
    }

    @Test
    void taskFailureReleasesScheduleForRetry() {
        var runner = mock(SchedulerRunner.class);
        var queued = new AtomicReference<Runnable>();
        TaskExecutor executor = queued::set;
        var worker = new SchedulerWorker(runner, executor, mock(ScheduleRepository.class));
        doThrow(new IllegalStateException("Failed")).doNothing().when(runner).run(1L);
        assertTrue(worker.submit(1L));
        queued.get().run();
        assertTrue(worker.submit(1L));
        queued.get().run();
        verify(runner, times(2)).run(1L);
    }

    @Test
    void checkerStopsSubmittingWhenPoolIsFull() {
        var repository = mock(ScheduleRepository.class);
        var worker = spy(new SchedulerWorker(mock(SchedulerRunner.class), mock(TaskExecutor.class), repository));
        when(repository.findDueIds(any(), anyLong(), any(org.springframework.data.domain.Pageable.class))).thenReturn(List.of(1L, 2L, 3L));
        org.mockito.Mockito.doReturn(true).when(worker).submit(1L);
        org.mockito.Mockito.doReturn(false).when(worker).submit(2L);
        worker.checkSchedules();
        verify(worker).submit(1L);
        verify(worker).submit(2L);
        verify(worker, never()).submit(3L);
    }

    @Test
    void unexpectedSubmissionFailureReleasesPendingIdAndPreservesCause() {
        var runner = mock(SchedulerRunner.class);
        var executor = mock(TaskExecutor.class);
        var cause = new IllegalStateException("Executor unavailable");
        var queued = new AtomicReference<Runnable>();
        doThrow(cause).doAnswer(invocation -> {
            queued.set(invocation.getArgument(0));
            return null;
        }).when(executor).execute(any(Runnable.class));
        var worker = new SchedulerWorker(runner, executor, mock(ScheduleRepository.class));
        var error = assertThrows(ScheduleSubmissionException.class, () -> worker.submit(1L));
        assertSame(cause, error.getCause());
        assertTrue(worker.submit(1L));
        queued.get().run();
        verify(runner).run(1L);
    }

    @Test
    void checkerContinuesAfterSubmissionError() {
        var repository = mock(ScheduleRepository.class);
        var worker = spy(new SchedulerWorker(mock(SchedulerRunner.class), mock(TaskExecutor.class), repository));
        when(repository.findDueIds(any(), anyLong(), any(org.springframework.data.domain.Pageable.class))).thenReturn(List.of(1L, 2L));
        doThrow(new ScheduleSubmissionException(1L,
                new IllegalStateException("Executor failed"))).when(worker).submit(1L);
        org.mockito.Mockito.doReturn(true).when(worker).submit(2L);
        assertDoesNotThrow(() -> worker.checkSchedules());
        verify(worker).submit(2L);
    }

    @Test
    void databaseFailureDoesNotPreventNextPoll() {
        var repository = mock(ScheduleRepository.class);
        var worker = spy(new SchedulerWorker(mock(SchedulerRunner.class), mock(TaskExecutor.class), repository));
        when(repository.findDueIds(any(), anyLong(), any(org.springframework.data.domain.Pageable.class)))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("Database offline"))
                .thenReturn(List.of(1L));
        org.mockito.Mockito.doReturn(true).when(worker).submit(1L);
        var checker = worker;
        assertDoesNotThrow(checker::checkSchedules);
        verify(worker, never()).submit(anyLong());
        checker.checkSchedules();
        verify(worker).submit(1L);
    }

    @Test
    void nullScheduleIdIsRejectedBeforeExecutorSubmission() {
        var executor = mock(TaskExecutor.class);
        var worker = new SchedulerWorker(mock(SchedulerRunner.class), executor, mock(ScheduleRepository.class));
        assertThrows(ScheduleSubmissionException.class, () -> worker.submit(null));
        verifyNoInteractions(executor);
    }

    @Test
    void workerPoolConfigurationRejectsInvalidValues() {
        var configuration = new SchedulerWorkerConfiguration();
        assertThrows(SchedulerConfigurationException.class, () -> configuration.scheduleExecutor(0, 32));
        assertThrows(SchedulerConfigurationException.class, () -> configuration.scheduleExecutor(4, -1));
    }

    @Test
    void realFullPoolRejectsWithoutRunningOnCallerThread() throws Exception {
        var executor = new SchedulerWorkerConfiguration().scheduleExecutor(1, 0);
        executor.initialize();
        var runner = mock(SchedulerRunner.class);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(invocation -> {
            started.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Test worker timed out");
            }
            return null;
        }).when(runner).run(1L);
        var worker = new SchedulerWorker(runner, executor, mock(ScheduleRepository.class));
        try {
            assertTrue(worker.submit(1L));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            assertFalse(worker.submit(2L));
            verify(runner, never()).run(2L);
            release.countDown();
            executor.getThreadPoolExecutor().shutdown();
            assertTrue(executor.getThreadPoolExecutor().awaitTermination(5, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            executor.shutdown();
        }
    }
}
