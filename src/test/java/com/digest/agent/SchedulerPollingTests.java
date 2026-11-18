package com.digest.agent;

import java.time.Instant;
import java.util.List;
import java.util.stream.LongStream;

import com.digest.agent.domain.scheduler.SchedulerRunner;
import com.digest.agent.domain.scheduler.SchedulerWorker;
import com.digest.agent.repository.ScheduleRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SchedulerPollingTests {
    private final ScheduleRepository repository = mock(ScheduleRepository.class);
    private final SchedulerWorker worker = spy(new SchedulerWorker(mock(SchedulerRunner.class), mock(org.springframework.core.task.TaskExecutor.class), repository));


    @Test
    void readsBatchesByLastIdWithSamePollTime() {
        var first = LongStream.rangeClosed(1, 100).boxed().toList();
        when(repository.findDueIds(any(), eq(0L), any())).thenReturn(first);
        when(repository.findDueIds(any(), eq(100L), any())).thenReturn(List.of(105L));
        org.mockito.Mockito.doReturn(true).when(worker).submit(anyLong());
        worker.checkSchedules();
        var time = ArgumentCaptor.forClass(Instant.class);
        var page = ArgumentCaptor.forClass(Pageable.class);
        var order = inOrder(repository, worker);
        order.verify(repository).findDueIds(time.capture(), eq(0L), page.capture());
        for (Long id : first) {
            order.verify(worker).submit(id);
        }
        order.verify(repository).findDueIds(time.capture(), eq(100L), page.capture());
        order.verify(worker).submit(105L);
        verifyNoMoreInteractions(repository);
        assertEquals(time.getAllValues().getFirst(), time.getAllValues().getLast());
        assertTrue(page.getAllValues().stream().allMatch(p -> p.getPageSize() == 100 && p.getOffset() == 0));
    }

    @Test
    void fullPoolStopsBeforeFetchingAnotherBatch() {
        when(repository.findDueIds(any(), eq(0L), any()))
                .thenReturn(LongStream.rangeClosed(1, 100).boxed().toList());
        org.mockito.Mockito.doReturn(true).when(worker).submit(1L);
        org.mockito.Mockito.doReturn(false).when(worker).submit(2L);
        worker.checkSchedules();
        verify(repository, times(1)).findDueIds(any(), eq(0L), any());
        verifyNoMoreInteractions(repository);
        verify(worker).submit(1L);
        verify(worker).submit(2L);
        
    }

    @Test
    void emptyResultDoesNotSubmitAnything() {
        when(repository.findDueIds(any(), eq(0L), any())).thenReturn(List.of());
        worker.checkSchedules();
        verify(worker, never()).submit(anyLong());
        verify(repository, times(1)).findDueIds(any(), eq(0L), any());
    }

    @Test
    void failureInLaterBatchRestartsFromBeginningOnNextPoll() {
        doReturn(LongStream.rangeClosed(1, 100).boxed().toList(), List.of(101L))
                .when(repository).findDueIds(any(), eq(0L), any());
        doThrow(new org.springframework.dao.DataAccessResourceFailureException("Connection lost"))
                .when(repository).findDueIds(any(), eq(100L), any());
        org.mockito.Mockito.doReturn(true).when(worker).submit(anyLong());
        assertDoesNotThrow(worker::checkSchedules);
        worker.checkSchedules();
        verify(repository, times(2)).findDueIds(any(), eq(0L), any());
        verify(repository).findDueIds(any(), eq(100L), any());
        verify(worker).submit(101L);
    }
}