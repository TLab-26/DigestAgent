package com.digest.agent.harness.tools;

import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.entity.Schedule;
import com.digest.agent.domain.exception.InvalidMcpServerException;
import com.digest.agent.domain.exception.InvalidScheduleCronException;
import com.digest.agent.domain.exception.ScheduleNotFoundException;
import com.digest.agent.domain.exception.InvalidScheduleException;
import com.digest.agent.domain.exception.InvalidScheduleTimezoneException;
import com.digest.agent.scheduler.ScheduleService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SchedulerToolsTests {

    private final ScheduleService scheduleService = mock(ScheduleService.class);
    private final SchedulerTools tools = new SchedulerTools(scheduleService);

    private ToolContext context(Long userId, String timezone) {
        return new ToolContext(Map.of(
                DigestAgentTools.CTX_USER_ID, userId,
                DigestAgentTools.CTX_TIMEZONE, timezone
        ));
    }

    @Test
    void springAiRegistersAllSchedulerTools() {
        ToolCallback[] callbacks = MethodToolCallbackProvider.builder()
                .toolObjects(tools)
                .build()
                .getToolCallbacks();

        Set<String> names = Arrays.stream(callbacks)
                .map(cb -> cb.getToolDefinition().name())
                .collect(Collectors.toSet());

        assertEquals(Set.of(
                "create_schedule", "list_active_schedules", "list_schedules",
                "get_schedule", "update_schedule", "delete_schedule"
        ), names);
    }

    @Test
    void createScheduleFormatsCreatedScheduleInUserTimezone() {
        McpServer server = McpServer.builder().id(3L).name("YouTrack").url("https://yt.local").build();
        Schedule created = Schedule.builder()
                .id(12L)
                .title("Утренний дайджест")
                .cronExpression("0 0 9 * * *")
                .promptTemplate("Собери обновления по задачам без повторов")
                .isActive(true)
                .nextRunAt(Instant.parse("2026-11-21T05:00:00Z"))
                .mcpServers(Set.of(server))
                .build();
        when(scheduleService.createSchedule(1L, "Утренний дайджест", "0 0 9 * * *",
                "Собери обновления по задачам без повторов", List.of(3L), null))
                .thenReturn(created);

        String response = tools.createSchedule(
                "Утренний дайджест",
                "0 0 9 * * *",
                "Собери обновления по задачам без повторов",
                List.of(3L),
                null,
                context(1L, "Europe/Samara")
        );

        assertTrue(response.contains("Расписание создано"));
        assertTrue(response.contains("id=12"));
        assertTrue(response.contains("период: 24 ч (1 сут.)"));
        assertTrue(response.contains("2026-11-21 09:00"));
        assertTrue(response.contains("YouTrack (id=3)"));
    }

    @Test
    void createSchedulePassesPeriodHoursAndFormatsDaysAndHours() {
        Schedule weekly = Schedule.builder()
                .id(13L)
                .title("Еженедельный обзор")
                .cronExpression("0 0 9 * * *")
                .promptTemplate("Итоги недели")
                .periodHours(168)
                .isActive(true)
                .nextRunAt(Instant.parse("2026-11-21T06:00:00Z"))
                .build();
        when(scheduleService.createSchedule(1L, "Еженедельный обзор", "0 0 9 * * *",
                "Итоги недели", List.of(3L), 168)).thenReturn(weekly);

        String response = tools.createSchedule(
                "Еженедельный обзор",
                "0 0 9 * * *",
                "Итоги недели",
                List.of(3L),
                168,
                context(1L, "Europe/Moscow")
        );

        assertTrue(response.contains("период: 168 ч (7 сут.)"));
        verify(scheduleService).createSchedule(1L, "Еженедельный обзор", "0 0 9 * * *",
                "Итоги недели", List.of(3L), 168);

        Schedule shortPeriod = Schedule.builder()
                .id(14L)
                .title("Короткий обзор")
                .cronExpression("0 0 */6 * * *")
                .promptTemplate("За 6 часов")
                .periodHours(6)
                .isActive(true)
                .build();
        when(scheduleService.listActiveSchedules(1L)).thenReturn(List.of(shortPeriod));
        String listResponse = tools.listActiveSchedules(context(1L, "Europe/Moscow"));
        assertTrue(listResponse.contains("период: 6 ч"));
        assertFalse(listResponse.contains("сут."));
    }

    @Test
    void createSchedulePassesNumericSessionIdAlongWithPeriod() {
        ToolContext context = new ToolContext(Map.of(
                DigestAgentTools.CTX_USER_ID, 1L, DigestAgentTools.CTX_SESSION_ID, 42));
        Schedule created = Schedule.builder().id(7L).title("Новости").periodHours(6).build();
        when(scheduleService.createSchedule(1L, "Новости", "0 0 9 * * *", "Итоги", List.of(), 6, 42L))
                .thenReturn(created);

        String result = tools.createSchedule("Новости", "0 0 9 * * *", "Итоги", List.of(), 6, context);

        assertTrue(result.contains("id=7"));
        verify(scheduleService).createSchedule(1L, "Новости", "0 0 9 * * *", "Итоги", List.of(), 6, 42L);
        verifyNoMoreInteractions(scheduleService);
    }

    @Test
    void createScheduleRejectsNonNumericSessionIdBeforeCallingService() {
        ToolContext context = new ToolContext(Map.of(
                DigestAgentTools.CTX_USER_ID, 1L, DigestAgentTools.CTX_SESSION_ID, "42"));

        assertThrows(IllegalStateException.class, () ->
                tools.createSchedule("Новости", "0 0 9 * * *", "Итоги", List.of(), null, context));
        verifyNoInteractions(scheduleService);
    }

    @Test
    void createScheduleReturnsReadableErrorOnInvalidCron() {
        when(scheduleService.createSchedule(1L, "Test", "0 9 * * *", "Prompt", null, null))
                .thenThrow(new InvalidScheduleCronException(null, "invalid cron expression"));

        String response = tools.createSchedule("Test", "0 9 * * *", "Prompt", null, null, context(1L, "Europe/Moscow"));

        assertTrue(response.contains("некорректное cron-выражение"));
        assertTrue(response.contains("0 0 9 * * *"));
    }

    @Test
    void listActiveSchedulesHandlesEmptyAndNonEmptyLists() {
        when(scheduleService.listActiveSchedules(1L)).thenReturn(List.of());
        assertEquals("Активных расписаний пока нет.", tools.listActiveSchedules(context(1L, "Europe/Moscow")));

        Schedule active = Schedule.builder()
                .id(4L)
                .title("Вечерняя сводка")
                .cronExpression("0 0 18 * * MON-FRI")
                .promptTemplate("Собери итоги дня")
                .isActive(true)
                .nextRunAt(Instant.parse("2026-11-21T15:00:00Z"))
                .build();
        when(scheduleService.listActiveSchedules(1L)).thenReturn(List.of(active));

        String response = tools.listActiveSchedules(context(1L, "Europe/Moscow"));
        assertTrue(response.contains("Активные расписания"));
        assertTrue(response.contains("id=4"));
        assertTrue(response.contains("Вечерняя сводка"));
        assertTrue(response.contains("2026-11-21 18:00"));
    }

    @Test
    void updateScheduleReturnsFormattedResultOrErrorMessage() {
        Schedule updated = Schedule.builder()
                .id(7L)
                .title("Обновлённый дайджест")
                .cronExpression("0 30 8 * * *")
                .promptTemplate("Новый промпт")
                .isActive(false)
                .nextRunAt(Instant.parse("2026-11-21T05:30:00Z"))
                .build();
        when(scheduleService.updateSchedule(1L, 7L, "Обновлённый дайджест", "0 30 8 * * *", "Новый промпт", false, null, 72))
                .thenReturn(updated);

        String ok = tools.updateSchedule(7L, "Обновлённый дайджест", "0 30 8 * * *", "Новый промпт", false, null, 72,
                context(1L, "Europe/Moscow"));
        assertTrue(ok.contains("Расписание обновлено"));
        assertTrue(ok.contains("на паузе"));

        when(scheduleService.updateSchedule(1L, 99L, "X", null, null, null, null, null))
                .thenThrow(new ScheduleNotFoundException(99L));

        String notFound = tools.updateSchedule(99L, "X", null, null, null, null, null, context(1L, "Europe/Moscow"));
        assertTrue(notFound.contains("Не удалось обновить расписание"));
        assertTrue(notFound.contains("99"));
    }

    @Test
    void listSchedulesFormatsPausedSchedulesToo() {
        Schedule paused = Schedule.builder()
                .id(8L)
                .title("Вечерняя сводка")
                .cronExpression("0 0 18 * * MON-FRI")
                .promptTemplate("Собери итоги дня")
                .isActive(false)
                .nextRunAt(Instant.parse("2026-11-21T15:00:00Z"))
                .build();
        when(scheduleService.listSchedules(1L)).thenReturn(List.of(paused));

        String response = tools.listSchedules(context(1L, "Europe/Moscow"));

        assertTrue(response.contains("Все расписания"));
        assertTrue(response.contains("id=8"));
        assertTrue(response.contains("на паузе"));
        assertTrue(response.contains("2026-11-21 18:00"));
    }

    @Test
    void getScheduleFormatsFoundScheduleAndReportsMissing() {
        Schedule schedule = Schedule.builder()
                .id(12L)
                .title("Утренний дайджест")
                .cronExpression("0 0 9 * * *")
                .promptTemplate("Собери обновления по задачам")
                .isActive(true)
                .nextRunAt(Instant.parse("2026-11-21T05:00:00Z"))
                .build();
        when(scheduleService.getSchedule(1L, 12L)).thenReturn(schedule);

        String found = tools.getSchedule(12L, context(1L, "Europe/Moscow"));
        assertTrue(found.contains("id=12"));
        assertTrue(found.contains("Собери обновления по задачам"));

        when(scheduleService.getSchedule(1L, 99L))
                .thenThrow(new ScheduleNotFoundException(99L));
        String missing = tools.getSchedule(99L, context(1L, "Europe/Moscow"));
        assertTrue(missing.contains("Не удалось получить расписание"));
        assertTrue(missing.contains("99"));
    }

    @Test
    void deleteScheduleReportsSuccessAndHandlesMissing() {
        Schedule deleted = Schedule.builder()
                .id(7L)
                .title("Удалённый дайджест")
                .cronExpression("0 0 9 * * *")
                .promptTemplate("Старый промпт")
                .isActive(false)
                .build();
        when(scheduleService.deleteSchedule(1L, 7L)).thenReturn(deleted);

        String success = tools.deleteSchedule(7L, context(1L, "Europe/Moscow"));
        assertTrue(success.contains("Расписание удалено"));
        assertTrue(success.contains("История сводок сохранена"));
        assertTrue(success.contains("на паузе"));

        when(scheduleService.deleteSchedule(1L, 99L))
                .thenThrow(new ScheduleNotFoundException(99L));
        String missing = tools.deleteSchedule(99L, context(1L, "Europe/Moscow"));
        assertTrue(missing.contains("Не удалось удалить расписание"));
        assertTrue(missing.contains("99"));
    }

    @Test
    void missingUserIdInToolContextThrowsIllegalStateException() {
        ToolContext emptyContext = new ToolContext(Map.of());

        assertThrows(IllegalStateException.class, () -> tools.listActiveSchedules(emptyContext));
        assertThrows(IllegalStateException.class, () -> tools.listSchedules(emptyContext));
        assertThrows(IllegalStateException.class, () -> tools.getSchedule(1L, emptyContext));
        assertThrows(IllegalStateException.class, () -> tools.deleteSchedule(1L, emptyContext));
        assertThrows(IllegalStateException.class, () -> tools.createSchedule("T", "0 0 9 * * *", "P", null, null, null));
    }

    @Test
    void createScheduleReturnsReadableErrorOnInvalidTimezoneOrMcpServer() {
        when(scheduleService.createSchedule(1L, "T1", "0 0 9 * * *", "P", null, null))
                .thenThrow(new InvalidScheduleTimezoneException(null, "invalid timezone"));
        when(scheduleService.createSchedule(1L, "T2", "0 0 9 * * *", "P", List.of(99L), null))
                .thenThrow(new InvalidMcpServerException("MCP-серверы не найдены или не принадлежат пользователю: [99]"));

        String tzError = tools.createSchedule("T1", "0 0 9 * * *", "P", null, null, context(1L, "Europe/Moscow"));
        String mcpError = tools.createSchedule("T2", "0 0 9 * * *", "P", List.of(99L), null, context(1L, "Europe/Moscow"));

        assertTrue(tzError.contains("Не удалось создать расписание:"));
        assertTrue(tzError.contains("invalid timezone"));
        assertTrue(mcpError.contains("Не удалось создать расписание:"));
        assertTrue(mcpError.contains("MCP-серверы не найдены или не принадлежат пользователю: [99]"));
    }

    @Test
    void updateScheduleReturnsReadableErrorOnInvalidCronAndInvalidSchedule() {
        when(scheduleService.updateSchedule(1L, 7L, null, "bad cron", null, null, null, null))
                .thenThrow(new InvalidScheduleCronException(7L, "bad cron"));
        when(scheduleService.updateSchedule(1L, 7L, "T", null, null, null, null, null))
                .thenThrow(new InvalidScheduleException(7L, "broken state"));

        String cronError = tools.updateSchedule(7L, null, "bad cron", null, null, null, null, context(1L, "Europe/Moscow"));
        String invalidError = tools.updateSchedule(7L, "T", null, null, null, null, null, context(1L, "Europe/Moscow"));

        assertTrue(cronError.contains("некорректное cron-выражение 'bad cron'"));
        assertTrue(cronError.contains("0 0 9 * * *"));
        assertTrue(invalidError.contains("Не удалось обновить расписание:"));
        assertTrue(invalidError.contains("broken state"));
    }

    @Test
    void formatScheduleIncludesLastRunHandlesNullNextRunAndSortsMultipleMcpServers() {
        McpServer nullIdServer = McpServer.builder().id(null).name("NoId").url("https://noid.local").build();
        McpServer secondServer = McpServer.builder().id(10L).name("Beta").url("https://b.local").build();
        McpServer firstServer = McpServer.builder().id(2L).name("Alpha").url("https://a.local").build();

        Schedule withServersAndLastRun = Schedule.builder()
                .id(5L)
                .title("С серверами")
                .cronExpression("0 0 9 * * *")
                .promptTemplate("Промпт 1")
                .isActive(true)
                .nextRunAt(null)
                .lastRunAt(Instant.parse("2026-11-20T06:00:00Z"))
                .mcpServers(Set.of(nullIdServer, secondServer, firstServer))
                .build();

        Schedule withoutServers = Schedule.builder()
                .id(6L)
                .title("Без серверов")
                .cronExpression("0 0 10 * * *")
                .promptTemplate("Промпт 2")
                .isActive(false)
                .nextRunAt(Instant.parse("2026-11-21T07:00:00Z"))
                .mcpServers(Set.of())
                .build();

        when(scheduleService.listActiveSchedules(1L)).thenReturn(List.of(withServersAndLastRun, withoutServers));

        String response = tools.listActiveSchedules(context(1L, "Europe/Moscow"));

        assertTrue(response.contains("следующий запуск: не запланирован"));
        assertTrue(response.contains("последний запуск: 2026-11-20 09:00"));
        assertTrue(response.contains("MCP-серверы: Alpha (id=2), Beta (id=10), NoId (id=null)"));
        assertTrue(response.contains("MCP-серверы: не указаны"));
    }

    @Test
    void resolveZoneIdFallsBackToMoscowOnMissingBlankOrInvalidTimezone() {
        Schedule active = Schedule.builder()
                .id(4L)
                .title("Тест")
                .cronExpression("0 0 9 * * *")
                .promptTemplate("Промпт")
                .isActive(true)
                .nextRunAt(Instant.parse("2026-11-21T06:00:00Z"))
                .build();
        when(scheduleService.listActiveSchedules(1L)).thenReturn(List.of(active));

        String missingTz = tools.listActiveSchedules(new ToolContext(Map.of(DigestAgentTools.CTX_USER_ID, 1L)));
        String blankTz = tools.listActiveSchedules(context(1L, "   "));
        String invalidTz = tools.listActiveSchedules(context(1L, "Mars/Olympus"));

        assertTrue(missingTz.contains("2026-11-21 09:00"));
        assertTrue(blankTz.contains("2026-11-21 09:00"));
        assertTrue(invalidTz.contains("2026-11-21 09:00"));
    }

    @Test
    void requireUserIdAcceptsNumericTypesAndRejectsInvalidType() {
        when(scheduleService.listActiveSchedules(1L)).thenReturn(List.of());

        String ok = tools.listActiveSchedules(new ToolContext(Map.of(DigestAgentTools.CTX_USER_ID, 1)));
        assertEquals("Активных расписаний пока нет.", ok);

        ToolContext invalidUserId = new ToolContext(Map.of(DigestAgentTools.CTX_USER_ID, "1"));
        assertThrows(IllegalStateException.class, () -> tools.listActiveSchedules(invalidUserId));
    }
}
