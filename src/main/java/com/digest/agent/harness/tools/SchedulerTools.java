package com.digest.agent.harness.tools;

import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.entity.Schedule;
import com.digest.agent.domain.exception.InvalidScheduleCronException;
import com.digest.agent.domain.exception.InvalidScheduleException;
import com.digest.agent.scheduler.ScheduleService;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Инструменты Agent Harness для управления расписаниями дайджестов (domain scheduler).
 */
@Component
@RequiredArgsConstructor
public class SchedulerTools {

    private static final String DEFAULT_TIMEZONE = "Europe/Moscow";
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z");

    private final ScheduleService scheduleService;

    @Tool(name = "create_schedule",
          description = "Создаёт новое активное расписание генерации дайджеста для текущего пользователя. "
                  + "Используй 6-польное Spring cron-выражение (секунды минуты часы день месяц день_недели), "
                  + "например '0 0 9 * * *' для ежедневного запуска в 09:00 по часовому поясу пользователя.")
    public String createSchedule(
            @ToolParam(description = "Короткое название расписания для пользователя, например: 'Утренний дайджест задач'")
            String title,
            @ToolParam(description = "6-польное Spring cron-выражение (секунды минуты часы день месяц день_недели), например: '0 0 9 * * *' или '0 0 9 * * MON-FRI'")
            String cronExpression,
            @ToolParam(description = "Подробная инструкция для LLM по сбору дайджеста: темы, предпочтения пользователя, требования избегать дублирования с прошлыми выпусками")
            String promptTemplate,
            @ToolParam(required = false, description = "Список ID подключённых MCP-серверов пользователя (можно узнать через list_mcp_servers). Можно не указывать.")
            List<Long> mcpServerIds,
            @ToolParam(required = false, description = "Период сбора данных для сводки в часах (не зависит от частоты запуска по cron). По умолчанию 24 (сутки). Примеры: 24 — за сутки, 72 — за 3 суток, 168 — за неделю (7 суток), 720 — за 30 суток.")
            Integer periodHours,
            ToolContext toolContext
    ) {
        Long userId = requireUserId(toolContext);
        ZoneId zoneId = resolveZoneId(toolContext);
        try {
            Object rawSession = toolContext.getContext().get(DigestAgentTools.CTX_SESSION_ID);
            if (rawSession != null && !(rawSession instanceof Number)) {
                throw new IllegalStateException("Некорректный тип sessionId в ToolContext");
            }
            Schedule created = rawSession instanceof Number number
                    ? scheduleService.createSchedule(userId, title, cronExpression, promptTemplate,
                            mcpServerIds, periodHours, number.longValue())
                    : scheduleService.createSchedule(userId, title, cronExpression, promptTemplate, mcpServerIds, periodHours);
            return "Расписание создано:\n" + formatSchedule(created, zoneId);
        } catch (InvalidScheduleCronException exception) {
            return "Ошибка: некорректное cron-выражение '" + cronExpression
                    + "'. Используй 6-польный формат Spring cron (секунды минуты часы день месяц день_недели), например '0 0 9 * * *'.";
        } catch (InvalidScheduleException exception) {
            return "Не удалось создать расписание: " + exception.getMessage();
        }
    }

    @Tool(name = "list_active_schedules",
          description = "Возвращает список активных расписаний дайджестов текущего пользователя")
    public String listActiveSchedules(ToolContext toolContext) {
        Long userId = requireUserId(toolContext);
        ZoneId zoneId = resolveZoneId(toolContext);
        List<Schedule> schedules = scheduleService.listActiveSchedules(userId);
        if (schedules.isEmpty()) {
            return "Активных расписаний пока нет.";
        }
        StringBuilder sb = new StringBuilder("Активные расписания:\n");
        for (Schedule schedule : schedules) {
            sb.append(formatSchedule(schedule, zoneId)).append('\n');
        }
        return sb.toString().strip();
    }

    @Tool(name = "list_schedules",
          description = "Возвращает все расписания дайджестов текущего пользователя, включая приостановленные. "
                  + "Используй, чтобы показать пользователю список его подписок вместе с состояниями.")
    public String listSchedules(ToolContext toolContext) {
        Long userId = requireUserId(toolContext);
        ZoneId zoneId = resolveZoneId(toolContext);
        List<Schedule> schedules = scheduleService.listSchedules(userId);
        if (schedules.isEmpty()) {
            return "Расписаний пока нет.";
        }
        StringBuilder sb = new StringBuilder("Все расписания:\n");
        for (Schedule schedule : schedules) {
            sb.append(formatSchedule(schedule, zoneId)).append('\n');
        }
        return sb.toString().strip();
    }

    @Tool(name = "get_schedule",
          description = "Возвращает подробности одного расписания дайджеста текущего пользователя по его ID: "
                  + "название, статус, cron, время запусков, шаблон промпта и MCP-серверы.")
    public String getSchedule(
            @ToolParam(description = "ID расписания, подробности которого нужно показать")
            Long scheduleId,
            ToolContext toolContext
    ) {
        Long userId = requireUserId(toolContext);
        ZoneId zoneId = resolveZoneId(toolContext);
        try {
            return "Расписание:\n" + formatSchedule(scheduleService.getSchedule(userId, scheduleId), zoneId);
        } catch (InvalidScheduleException exception) {
            return "Не удалось получить расписание: " + exception.getMessage();
        }
    }

    @Tool(name = "delete_schedule",
          description = "Удаляет расписание дайджеста текущего пользователя по ID: новые запуски прекращаются, "
                  + "но ранее сохранённые дайджесты остаются в истории. Перед вызовом обязательно получи явное "
                  + "подтверждение пользователя, сообщив ему, что история сводок сохранится.")
    public String deleteSchedule(
            @ToolParam(description = "ID расписания, которое нужно удалить")
            Long scheduleId,
            ToolContext toolContext
    ) {
        Long userId = requireUserId(toolContext);
        ZoneId zoneId = resolveZoneId(toolContext);
        try {
            Schedule deleted = scheduleService.deleteSchedule(userId, scheduleId);
            return "Расписание удалено, новые запуски прекращены. История сводок сохранена:\n"
                    + formatSchedule(deleted, zoneId);
        } catch (InvalidScheduleException exception) {
            return "Не удалось удалить расписание: " + exception.getMessage();
        }
    }

    @Tool(name = "update_schedule",
          description = "Редактирует существующее расписание текущего пользователя по ID: "
                  + "можно изменить название, 6-польный Spring cron, период сбора данных (periodHours), шаблон промпта, привязанные MCP-серверы "
                  + "или поставить расписание на паузу / возобновить (isActive). Непереданные поля сохраняют прежние значения.")
    public String updateSchedule(
            @ToolParam(description = "ID расписания, которое нужно изменить")
            Long scheduleId,
            @ToolParam(required = false, description = "Новое название расписания")
            String title,
            @ToolParam(required = false, description = "Новое 6-польное Spring cron-выражение, например '0 30 8 * * MON-FRI'")
            String cronExpression,
            @ToolParam(required = false, description = "Новый шаблон промпта для генерации дайджеста")
            String promptTemplate,
            @ToolParam(required = false, description = "true — включить/возобновить расписание, false — поставить на паузу")
            Boolean isActive,
            @ToolParam(required = false, description = "Новый список ID MCP-серверов пользователя (полностью заменяет текущий список)")
            List<Long> mcpServerIds,
            @ToolParam(required = false, description = "Новый период сбора данных для сводки в часах (например: 24 — сутки, 168 — неделя). Не зависит от частоты запуска по cron.")
            Integer periodHours,
            ToolContext toolContext
    ) {
        Long userId = requireUserId(toolContext);
        ZoneId zoneId = resolveZoneId(toolContext);
        try {
            Schedule updated = scheduleService.updateSchedule(
                    userId, scheduleId, title, cronExpression, promptTemplate, isActive, mcpServerIds, periodHours
            );
            return "Расписание обновлено:\n" + formatSchedule(updated, zoneId);
        } catch (InvalidScheduleCronException exception) {
            return "Ошибка: некорректное cron-выражение '" + cronExpression
                    + "'. Используй 6-польный формат Spring cron (секунды минуты часы день месяц день_недели), например '0 0 9 * * *'.";
        } catch (InvalidScheduleException exception) {
            return "Не удалось обновить расписание: " + exception.getMessage();
        }
    }

    private String formatSchedule(Schedule schedule, ZoneId zoneId) {
        StringBuilder sb = new StringBuilder();
        sb.append("- [id=").append(schedule.getId()).append("] ")
                .append(schedule.getTitle())
                .append(" | статус: ").append(state(schedule))
                .append(" | cron: ").append(schedule.getCronExpression())
                .append(" | период: ").append(formatPeriod(schedule.getPeriodHours()))
                .append(" | следующий запуск: ").append(formatInstant(schedule.getNextRunAt(), zoneId));

        if (schedule.getLastRunAt() != null) {
            sb.append(" | последний запуск: ").append(formatInstant(schedule.getLastRunAt(), zoneId));
        }

        if (schedule.getMcpServers() != null && !schedule.getMcpServers().isEmpty()) {
            String servers = schedule.getMcpServers().stream()
                    .sorted(Comparator.comparing(McpServer::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                    .map(s -> s.getName() + " (id=" + s.getId() + ")")
                    .collect(Collectors.joining(", "));
            sb.append(" | MCP-серверы: ").append(servers);
        } else {
            sb.append(" | MCP-серверы: не указаны");
        }

        sb.append("\n  Промпт: ").append(schedule.getPromptTemplate());
        return sb.toString();
    }

    private String state(Schedule schedule) {
        if (schedule.getDeletedAt() != null) {
            return "удалено";
        }
        return schedule.isActive() ? "активно" : "на паузе";
    }

    private String formatPeriod(int hours) {
        if (hours % 24 == 0) {
            return hours + " ч (" + (hours / 24) + " сут.)";
        }
        return hours + " ч";
    }

    private String formatInstant(Instant instant, ZoneId zoneId) {
        if (instant == null) {
            return "не запланирован";
        }
        return TIME_FMT.format(instant.atZone(zoneId));
    }

    private Long requireUserId(ToolContext toolContext) {
        if (toolContext == null || !toolContext.getContext().containsKey(DigestAgentTools.CTX_USER_ID)) {
            throw new IllegalStateException("В ToolContext отсутствует userId");
        }
        Object raw = toolContext.getContext().get(DigestAgentTools.CTX_USER_ID);
        if (raw instanceof Number number) {
            return number.longValue();
        }
        throw new IllegalStateException("Некорректный тип userId в ToolContext: " + raw);
    }

    private ZoneId resolveZoneId(ToolContext toolContext) {
        if (toolContext != null && toolContext.getContext().get(DigestAgentTools.CTX_TIMEZONE) instanceof String tz && !tz.isBlank()) {
            try {
                return ZoneId.of(tz);
            } catch (DateTimeException ignored) {
                return ZoneId.of(DEFAULT_TIMEZONE);
            }
        }
        return ZoneId.of(DEFAULT_TIMEZONE);
    }
}
