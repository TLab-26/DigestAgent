package com.digest.agent.scheduler;

import com.digest.agent.domain.entity.Schedule;
import com.digest.agent.domain.exception.InvalidScheduleException;
import com.digest.agent.domain.exception.InvalidScheduleCronException;
import com.digest.agent.domain.exception.InvalidScheduleTimezoneException;
import com.digest.agent.domain.exception.MissingScheduleTaskException;
import com.digest.agent.domain.exception.ScheduleExecutionException;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.repository.ScheduleRepository;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SchedulerRunnerTests {
    private final ScheduleRepository repository = mock(ScheduleRepository.class);
    private final ScheduleTask task = mock(ScheduleTask.class);
    private final SchedulerRunner runner = new SchedulerRunner(repository, List.of(task), new SchedulerChecker(), new ScheduleUpdater(new ScheduleCalculator()));

    private Schedule schedule() {
        Schedule schedule = Schedule.builder().id(1L)
                .user(User.builder().timezone("Europe/Samara").build())
                .cronExpression("0 0 9 * * *")
                .createdAt(Instant.parse("2025-01-01T00:00:00Z"))
                .nextRunAt(Instant.parse("2025-01-01T05:00:00Z")).build();
        when(repository.findForExecution(1L)).thenReturn(Optional.of(schedule));
        return schedule;
    }

    @Test
    void executesOverdueScheduleAndAdvancesNextRunInUserTimezone() {
        Schedule schedule = schedule();
        Instant before = Instant.now();
        runner.run(1L);
        verify(task).execute(schedule);
        assertFalse(schedule.getLastRunAt().isBefore(before));
        assertTrue(schedule.getNextRunAt().isAfter(schedule.getLastRunAt()));
        assertEquals(9, schedule.getNextRunAt().atZone(java.time.ZoneId.of("Europe/Samara")).getHour());
    }

    @Test
    void skipsFutureInactiveAndLockedSchedules() {
        Schedule schedule = schedule();
        schedule.setNextRunAt(Instant.now().plusSeconds(3600));
        runner.run(1L);
        schedule.setNextRunAt(Instant.EPOCH);
        schedule.setActive(false);
        runner.run(1L);
        schedule.setActive(true);
        schedule.setLockedUntil(Instant.now().plusSeconds(3600));
        runner.run(1L);
        verifyNoInteractions(task);
        assertNull(schedule.getLastRunAt());
    }

    @Test
    void successfulRunClearsPreviousFailure() {
        Schedule schedule = schedule();
        schedule.setLastErrorCode("DIGEST_GENERATION_FAILED");
        schedule.setLastErrorMessage("Не удалось получить данные источников.");
        schedule.setLastErrorAt(Instant.now().minusSeconds(60));
        schedule.setLockedUntil(Instant.now().minusSeconds(30));

        runner.run(1L);

        verify(task).execute(schedule);
        assertNotNull(schedule.getLastRunAt());
        assertNull(schedule.getLastErrorCode());
        assertNull(schedule.getLastErrorMessage());
        assertNull(schedule.getLastErrorAt());
        assertNull(schedule.getLockedUntil());
    }

    @Test
    void skipsDeletedSchedule() {
        Schedule schedule = schedule();
        schedule.setDeletedAt(Instant.now());

        runner.run(1L);

        verifyNoInteractions(task);
        assertNull(schedule.getLastRunAt());
    }

    @Test
    void initializesNextRunUsingCreationTimeAndTimezone() {
        Schedule schedule = schedule();
        schedule.setCreatedAt(Instant.parse("2099-01-01T00:00:00Z"));
        schedule.setNextRunAt(null);
        runner.run(1L);
        assertEquals(Instant.parse("2099-01-01T05:00:00Z"), schedule.getNextRunAt());
        verifyNoInteractions(task);
    }

    @Test
    void failureDoesNotAdvanceSchedule() {
        Schedule schedule = schedule();
        Instant due = schedule.getNextRunAt();
        doThrow(new IllegalStateException("Task failed")).when(task).execute(schedule);
        var exception = assertThrows(ScheduleExecutionException.class, () -> runner.run(1L));
        assertInstanceOf(IllegalStateException.class, exception.getCause());
        assertEquals(due, schedule.getNextRunAt());
        assertNull(schedule.getLastRunAt());
    }

    @Test
    void missingHandlerDoesNotConsumeSchedule() {
        Schedule schedule = schedule();
        SchedulerRunner unconfigured = new SchedulerRunner(repository, List.of(), new SchedulerChecker(), new ScheduleUpdater(new ScheduleCalculator()));
        assertThrows(MissingScheduleTaskException.class, () -> unconfigured.run(1L));
        assertNull(schedule.getLastRunAt());
    }

    @Test
    void invalidCronAndTimezoneProduceDomainErrorsWithoutExecutingTask() {
        var schedule = schedule();
        schedule.setCronExpression("broken cron");
        var cronError = assertThrows(InvalidScheduleCronException.class, () -> runner.run(1L));
        assertInstanceOf(IllegalArgumentException.class, cronError.getCause());
        assertTrue(cronError.getMessage().contains("1"));
        schedule.setCronExpression("0 0 9 * * *");
        schedule.getUser().setTimezone("Invalid/Zone");
        var zoneError = assertThrows(InvalidScheduleTimezoneException.class, () -> runner.run(1L));
        assertInstanceOf(java.time.DateTimeException.class, zoneError.getCause());
        verifyNoInteractions(task);
        assertNull(schedule.getLastRunAt());
    }

    @Test
    void incompleteScheduleProducesDomainErrors() {
        var schedule = schedule();
        schedule.setCronExpression(null);
        assertThrows(InvalidScheduleException.class, () -> runner.run(1L));
        schedule.setCronExpression("0 0 9 * * *");
        schedule.setUser(null);
        assertThrows(InvalidScheduleException.class, () -> runner.run(1L));
        schedule.setUser(User.builder().timezone("Europe/Samara").build());
        schedule.setNextRunAt(null);
        schedule.setCreatedAt(null);
        assertThrows(InvalidScheduleException.class, () -> runner.run(1L));
        verifyNoInteractions(task);
    }

    @Test
    void missingOrLockedByAnotherInstanceScheduleIsSkipped() {
        when(repository.findForExecution(1L)).thenReturn(Optional.empty());
        assertDoesNotThrow(() -> runner.run(1L));
        verifyNoInteractions(task);
    }

    @Test
    void secondInvocationDoesNotRepeatCompletedRun() {
        schedule();
        runner.run(1L);
        runner.run(1L);
        verify(task, times(1)).execute(any());
    }

    @Test
    void scheduleWithoutPossibleNextRunIsDisabled() {
        var schedule = schedule();
        schedule.setCronExpression("0 0 0 30 2 *");
        schedule.setNextRunAt(null);
        runner.run(1L);
        assertFalse(schedule.isActive());
        assertNull(schedule.getNextRunAt());
        verifyNoInteractions(task);
    }

    @Test
    void customExecutionErrorRollsBackThroughSpringTransactionProxy() {
        schedule();
        var failure = new IllegalStateException("Task failed");
        doThrow(failure).when(task).execute(any());
        var manager = mock(org.springframework.transaction.PlatformTransactionManager.class);
        var status = new org.springframework.transaction.support.SimpleTransactionStatus();
        when(manager.getTransaction(any())).thenReturn(status);
        var interceptor = new org.springframework.transaction.interceptor.TransactionInterceptor();
        interceptor.setTransactionManager(manager);
        interceptor.setTransactionAttributeSource(
                new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource());
        var factory = new org.springframework.aop.framework.ProxyFactory(runner);
        factory.setProxyTargetClass(true);
        factory.addAdvice(interceptor);
        var proxy = (SchedulerRunner) factory.getProxy();
        var error = assertThrows(ScheduleExecutionException.class, () -> proxy.run(1L));
        assertSame(failure, error.getCause());
        verify(manager).rollback(status);
        verify(manager, never()).commit(any());
    }
}
