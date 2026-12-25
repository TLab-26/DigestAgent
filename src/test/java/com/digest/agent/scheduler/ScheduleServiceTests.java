package com.digest.agent.scheduler;

import com.digest.agent.domain.entity.ChatSession;
import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.entity.Schedule;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.exception.InvalidMcpServerException;
import com.digest.agent.domain.exception.InvalidScheduleCronException;
import com.digest.agent.domain.exception.InvalidScheduleException;
import com.digest.agent.domain.exception.InvalidScheduleRequestException;
import com.digest.agent.domain.exception.ScheduleNotFoundException;
import com.digest.agent.domain.exception.SchedulerException;
import com.digest.agent.domain.repository.ChatSessionRepository;
import com.digest.agent.domain.repository.McpServerRepository;
import com.digest.agent.domain.repository.ScheduleRepository;
import com.digest.agent.domain.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ScheduleServiceTests {

    private final ScheduleRepository scheduleRepository = mock(ScheduleRepository.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final McpServerRepository mcpServerRepository = mock(McpServerRepository.class);
    private final ChatSessionRepository chatSessionRepository = mock(ChatSessionRepository.class);
    private final ScheduleCalculator scheduleCalculator = new ScheduleCalculator();
    private final ScheduleService service = new ScheduleService(
            scheduleRepository, userRepository, mcpServerRepository, chatSessionRepository, scheduleCalculator
    );

    private User user(Long id, String timezone) {
        return User.builder()
                .id(id)
                .username("dev")
                .timezone(timezone)
                .build();
    }

    @Test
    void createScheduleComputesNextRunInUserTimezoneAndBindsMcpServers() {
        User user = user(1L, "Europe/Samara");
        McpServer jira = McpServer.builder().id(10L).user(user).name("Jira").url("https://jira.local").build();
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(mcpServerRepository.findByUserIdAndIdIn(1L, Set.of(10L))).thenReturn(List.of(jira));
        when(scheduleRepository.save(any(Schedule.class))).thenAnswer(inv -> {
            Schedule saved = inv.getArgument(0);
            saved.setId(42L);
            return saved;
        });

        Schedule created = service.createSchedule(
                1L,
                "  Утренний дайджест  ",
                "0 0 9 * * *",
                "  Собери задачи без повторов  ",
                List.of(10L, 10L)
        );

        assertEquals(42L, created.getId());
        assertEquals("Утренний дайджест", created.getTitle());
        assertEquals("0 0 9 * * *", created.getCronExpression());
        assertEquals("Собери задачи без повторов", created.getPromptTemplate());
        assertTrue(created.isActive());
        assertNotNull(created.getNextRunAt());
        assertEquals(9, created.getNextRunAt().atZone(ZoneId.of("Europe/Samara")).getHour());
        assertEquals(Set.of(jira), created.getMcpServers());
        assertEquals(24, created.getPeriodHours());
        verify(scheduleRepository).save(any(Schedule.class));
    }

    @Test
    void createScheduleStoresExplicitPeriodHoursIndependentlyOfCron() {
        User user = user(1L, "Europe/Samara");
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(scheduleRepository.save(any(Schedule.class))).thenAnswer(inv -> inv.getArgument(0));

        Schedule created = service.createSchedule(
                1L,
                "Ежедневная сводка за неделю",
                "0 0 9 * * *",
                "Собери события за неделю",
                null,
                168
        );

        assertEquals("0 0 9 * * *", created.getCronExpression());
        assertEquals(168, created.getPeriodHours());
    }

    @Test
    void createScheduleSavesOwnedOriginSessionAndPeriodTogether() {
        User user = user(1L, "Europe/Moscow");
        ChatSession session = ChatSession.builder().id(42L).user(user).build();
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(chatSessionRepository.findByIdAndUserId(42L, 1L)).thenReturn(Optional.of(session));
        when(scheduleRepository.save(any(Schedule.class))).thenAnswer(inv -> inv.getArgument(0));

        Schedule created = service.createSchedule(1L, "Новости", "0 0 9 * * *", "Итоги", null, 6, 42L);

        assertSame(session, created.getOriginSession());
        assertEquals(6, created.getPeriodHours());
        verify(scheduleRepository).save(same(created));
    }

    @Test
    void createScheduleRejectsUnknownOrForeignOriginBeforeSaving() {
        when(userRepository.findById(1L)).thenReturn(Optional.of(user(1L, "Europe/Moscow")));
        when(chatSessionRepository.findByIdAndUserId(42L, 1L)).thenReturn(Optional.empty());

        assertThrows(InvalidScheduleRequestException.class, () ->
                service.createSchedule(1L, "Новости", "0 0 9 * * *", "Итоги", null, null, 42L));

        verify(chatSessionRepository).findByIdAndUserId(42L, 1L);
        verifyNoInteractions(scheduleRepository);
    }

    @Test
    void createScheduleRejectsInvalidPeriodHours() {
        User user = user(1L, "Europe/Moscow");
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));

        assertThrows(InvalidScheduleRequestException.class, () ->
                service.createSchedule(1L, "Title", "0 0 9 * * *", "Prompt", null, 0));
        assertThrows(InvalidScheduleRequestException.class, () ->
                service.createSchedule(1L, "Title", "0 0 9 * * *", "Prompt", null, -5));
        assertThrows(InvalidScheduleRequestException.class, () ->
                service.createSchedule(1L, "Title", "0 0 9 * * *", "Prompt", null, 8761));

        verify(scheduleRepository, never()).save(any());
    }

    @Test
    void updateScheduleUpdatesPeriodHoursAndPreservesWhenNull() {
        User user = user(1L, "Europe/Moscow");
        Schedule existing = Schedule.builder()
                .id(7L)
                .user(user)
                .title("Title")
                .cronExpression("0 0 9 * * *")
                .promptTemplate("Prompt")
                .isActive(true)
                .periodHours(24)
                .mcpServers(new HashSet<>())
                .build();
        when(scheduleRepository.findByIdAndUserId(7L, 1L)).thenReturn(Optional.of(existing));
        when(scheduleRepository.save(any(Schedule.class))).thenAnswer(inv -> inv.getArgument(0));

        Schedule updated = service.updateSchedule(1L, 7L, null, null, null, null, null, 168);
        assertEquals(168, updated.getPeriodHours());

        Schedule preserved = service.updateSchedule(1L, 7L, "Renamed", null, null, null, null, null);
        assertEquals(168, preserved.getPeriodHours());

        assertThrows(InvalidScheduleRequestException.class, () ->
                service.updateSchedule(1L, 7L, null, null, null, null, null, 0));
        assertThrows(InvalidScheduleRequestException.class, () ->
                service.updateSchedule(1L, 7L, null, null, null, null, null, -1));
        assertThrows(InvalidScheduleRequestException.class, () ->
                service.updateSchedule(1L, 7L, null, null, null, null, null, 8761));
    }

    @Test
    void createScheduleRejectsInvalidAndImpossibleCron() {
        User user = user(1L, "Europe/Moscow");
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));

        assertThrows(InvalidScheduleCronException.class, () ->
                service.createSchedule(1L, "Title", "0 9 * * *", "Prompt", null));
        assertThrows(InvalidScheduleCronException.class, () ->
                service.createSchedule(1L, "Title", "0 0 0 30 2 *", "Prompt", null));

        verify(scheduleRepository, never()).save(any());
    }

    @Test
    void createScheduleRejectsBlankFieldsAndForeignMcpServers() {
        User user = user(1L, "Europe/Moscow");
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(mcpServerRepository.findByUserIdAndIdIn(1L, Set.of(10L, 99L)))
                .thenReturn(List.of(McpServer.builder().id(10L).user(user).name("Jira").url("https://jira.local").build()));

        assertThrows(InvalidScheduleRequestException.class, () ->
                service.createSchedule(1L, "   ", "0 0 9 * * *", "Prompt", null));
        assertThrows(InvalidScheduleRequestException.class, () ->
                service.createSchedule(1L, "Title", "0 0 9 * * *", "", null));

        InvalidMcpServerException foreignServerError = assertThrows(InvalidMcpServerException.class, () ->
                service.createSchedule(1L, "Title", "0 0 9 * * *", "Prompt", List.of(10L, 99L)));
        assertTrue(foreignServerError.getMessage().contains("99"));
        verify(scheduleRepository, never()).save(any());
    }

    @Test
    void listActiveSchedulesReturnsActiveSchedulesForUser() {
        Schedule active = Schedule.builder().id(5L).title("Active").isActive(true).build();
        when(scheduleRepository.findByUserIdAndIsActiveTrueAndDeletedAtIsNullOrderByNextRunAtAscIdAsc(1L))
                .thenReturn(List.of(active));

        List<Schedule> result = service.listActiveSchedules(1L);

        assertEquals(List.of(active), result);
    }

    @Test
    void getScheduleReturnsOwnScheduleAndRejectsMissing() {
        Schedule schedule = Schedule.builder().id(7L).title("Моё расписание").build();
        when(scheduleRepository.findByIdAndUserId(7L, 1L)).thenReturn(Optional.of(schedule));
        when(scheduleRepository.findByIdAndUserId(99L, 1L)).thenReturn(Optional.empty());

        assertEquals(schedule, service.getSchedule(1L, 7L));
        ScheduleNotFoundException error = assertThrows(ScheduleNotFoundException.class, () -> service.getSchedule(1L, 99L));
        assertTrue(error.getMessage().contains("99"));
    }

    @Test
    void listSchedulesReturnsActiveAndPausedSchedulesForUser() {
        Schedule active = Schedule.builder().id(5L).title("Active").isActive(true).build();
        Schedule paused = Schedule.builder().id(6L).title("Paused").isActive(false).build();
        when(scheduleRepository.findByUserIdAndDeletedAtIsNullOrderByNextRunAtAscIdAsc(1L)).thenReturn(List.of(active, paused));

        assertEquals(List.of(active, paused), service.listSchedules(1L));
    }

    @Test
    void deleteScheduleDeactivatesScheduleWithoutRemovingIt() {
        Schedule schedule = Schedule.builder()
                .id(7L)
                .user(user(1L, "Europe/Moscow"))
                .title("Утренний дайджест")
                .cronExpression("0 0 9 * * *")
                .promptTemplate("Собери задачи")
                .isActive(true)
                .nextRunAt(Instant.parse("2026-11-24T06:00:00Z"))
                .mcpServers(new HashSet<>())
                .build();
        when(scheduleRepository.findByIdAndUserId(7L, 1L)).thenReturn(Optional.of(schedule));
        when(scheduleRepository.save(any(Schedule.class))).thenAnswer(inv -> inv.getArgument(0));

        Schedule deleted = service.deleteSchedule(1L, 7L);

        assertFalse(deleted.isActive());
        assertEquals("Утренний дайджест", deleted.getTitle());
        assertEquals("Собери задачи", deleted.getPromptTemplate());
        assertNull(deleted.getNextRunAt());
        assertNotNull(deleted.getDeletedAt());
        verify(scheduleRepository).save(schedule);
    }

    @Test
    void deleteScheduleIsIdempotentForInactiveSchedule() {
        Schedule schedule = Schedule.builder().id(7L).title("Уже на паузе").isActive(false).deletedAt(Instant.now()).build();
        when(scheduleRepository.findByIdAndUserId(7L, 1L)).thenReturn(Optional.of(schedule));

        assertSame(schedule, service.deleteSchedule(1L, 7L));
        verify(scheduleRepository, never()).save(any());
    }

    @Test
    void deleteScheduleRejectsMissingSchedule() {
        when(scheduleRepository.findByIdAndUserId(99L, 1L)).thenReturn(Optional.empty());

        assertThrows(ScheduleNotFoundException.class, () -> service.deleteSchedule(1L, 99L));
        verify(scheduleRepository, never()).save(any());
    }

    @Test
    void updateScheduleModifiesProvidedFieldsAndRecalculatesNextRun() {
        User user = user(1L, "Europe/Samara");
        Instant oldNextRun = Instant.parse("2025-01-01T05:00:00Z");
        Schedule existing = Schedule.builder()
                .id(7L)
                .user(user)
                .title("Old title")
                .cronExpression("0 0 9 * * *")
                .promptTemplate("Old prompt")
                .isActive(false)
                .nextRunAt(oldNextRun)
                .mcpServers(new HashSet<>())
                .build();

        McpServer git = McpServer.builder().id(20L).user(user).name("GitLab").url("https://git.local").build();
        when(scheduleRepository.findByIdAndUserId(7L, 1L)).thenReturn(Optional.of(existing));
        when(mcpServerRepository.findByUserIdAndIdIn(1L, Set.of(20L))).thenReturn(List.of(git));
        when(scheduleRepository.save(any(Schedule.class))).thenAnswer(inv -> inv.getArgument(0));

        Schedule updated = service.updateSchedule(
                1L, 7L, "New title", "0 30 8 * * *", "New prompt", true, List.of(20L)
        );

        assertEquals("New title", updated.getTitle());
        assertEquals("0 30 8 * * *", updated.getCronExpression());
        assertEquals("New prompt", updated.getPromptTemplate());
        assertTrue(updated.isActive());
        assertEquals(Set.of(git), updated.getMcpServers());
        assertNotEquals(oldNextRun, updated.getNextRunAt());
        assertEquals(8, updated.getNextRunAt().atZone(ZoneId.of("Europe/Samara")).getHour());
        assertEquals(30, updated.getNextRunAt().atZone(ZoneId.of("Europe/Samara")).getMinute());
    }

    @Test
    void updateScheduleRejectsMissingOrForeignSchedule() {
        when(scheduleRepository.findByIdAndUserId(99L, 1L)).thenReturn(Optional.empty());

        assertThrows(ScheduleNotFoundException.class, () ->
                service.updateSchedule(1L, 99L, "Title", null, null, null, null));
        verify(scheduleRepository, never()).save(any());
    }

    @Test
    void rejectsDeletedScheduleForReadingAndUpdating() {
        Schedule deleted = Schedule.builder()
                .id(7L)
                .title("Deleted")
                .cronExpression("0 0 9 * * *")
                .promptTemplate("Prompt")
                .deletedAt(Instant.now())
                .build();
        when(scheduleRepository.findByIdAndUserId(7L, 1L)).thenReturn(Optional.of(deleted));

        assertThrows(ScheduleNotFoundException.class, () -> service.getSchedule(1L, 7L));
        assertThrows(ScheduleNotFoundException.class, () ->
                service.updateSchedule(1L, 7L, "New title", null, null, true, null));
        verify(scheduleRepository, never()).save(any());
    }

    @Test
    void nullIdentifiersAreRejectedWithRequestException() {
        assertThrows(InvalidScheduleRequestException.class, () ->
                service.createSchedule(null, "Title", "0 0 9 * * *", "Prompt", null));
        assertThrows(InvalidScheduleRequestException.class, () -> service.listActiveSchedules(null));
        assertThrows(InvalidScheduleRequestException.class, () -> service.listSchedules(null));
        assertThrows(InvalidScheduleRequestException.class, () -> service.getSchedule(null, 1L));
        assertThrows(InvalidScheduleRequestException.class, () -> service.getSchedule(1L, null));
        assertThrows(InvalidScheduleRequestException.class, () -> service.deleteSchedule(null, 1L));
        assertThrows(InvalidScheduleRequestException.class, () -> service.deleteSchedule(1L, null));
        assertThrows(InvalidScheduleRequestException.class, () ->
                service.updateSchedule(null, 1L, null, null, null, null, null));
        assertThrows(InvalidScheduleRequestException.class, () ->
                service.updateSchedule(1L, null, null, null, null, null, null));

        verifyNoInteractions(scheduleRepository, userRepository, mcpServerRepository);
    }

    @Test
    void updateScheduleRejectsEmptyMcpServerList() {
        Schedule existing = Schedule.builder()
                .id(7L)
                .user(user(1L, "Europe/Moscow"))
                .title("Старое название")
                .cronExpression("0 0 9 * * *")
                .promptTemplate("Старый промпт")
                .isActive(true)
                .mcpServers(new HashSet<>())
                .build();
        when(scheduleRepository.findByIdAndUserId(7L, 1L)).thenReturn(Optional.of(existing));

        InvalidMcpServerException error = assertThrows(InvalidMcpServerException.class, () ->
                service.updateSchedule(1L, 7L, null, null, null, null, List.of()));

        assertTrue(error.getMessage().contains("MCP-сервер"));
        verify(mcpServerRepository, never()).findByUserIdAndIdIn(any(), any());
        verify(scheduleRepository, never()).save(any());
    }

    @Test
    void typedExceptionsBelongToSchedulerHierarchy() {
        assertInstanceOf(SchedulerException.class, new InvalidScheduleRequestException("reason"));
        assertInstanceOf(InvalidScheduleException.class, new ScheduleNotFoundException(1L));
        assertInstanceOf(InvalidScheduleException.class, new InvalidMcpServerException("reason"));
        assertInstanceOf(SchedulerException.class, new InvalidScheduleRequestException(1L, "reason"));
        assertInstanceOf(SchedulerException.class, new InvalidMcpServerException(1L, "reason"));
    }
}
