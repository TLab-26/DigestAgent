package com.digest.agent.scheduler;

import com.digest.agent.domain.entity.ChatSession;
import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.entity.Schedule;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.exception.InvalidMcpServerException;
import com.digest.agent.domain.exception.InvalidScheduleCronException;
import com.digest.agent.domain.exception.InvalidScheduleRequestException;
import com.digest.agent.domain.exception.ScheduleNotFoundException;
import com.digest.agent.domain.repository.ChatSessionRepository;
import com.digest.agent.domain.repository.McpServerRepository;
import com.digest.agent.domain.repository.ScheduleRepository;
import com.digest.agent.domain.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ScheduleService {

    private final ScheduleRepository scheduleRepository;
    private final UserRepository userRepository;
    private final McpServerRepository mcpServerRepository;
    private final ChatSessionRepository chatSessionRepository;
    private final ScheduleCalculator scheduleCalculator;

    @Transactional
    public Schedule createSchedule(
            Long userId,
            String title,
            String cronExpression,
            String promptTemplate,
            Collection<Long> mcpServerIds
    ) {
        return createSchedule(userId, title, cronExpression, promptTemplate, mcpServerIds, null);
    }

    @Transactional
    public Schedule createSchedule(
            Long userId,
            String title,
            String cronExpression,
            String promptTemplate,
            Collection<Long> mcpServerIds,
            Integer periodHours
    ) {
        return createSchedule(userId, title, cronExpression, promptTemplate, mcpServerIds, periodHours, null);
    }

    @Transactional
    public Schedule createSchedule(
            Long userId,
            String title,
            String cronExpression,
            String promptTemplate,
            Collection<Long> mcpServerIds,
            Integer periodHours,
            Long originSessionId
    ) {
        requireUserId(userId);
        String normalizedTitle = requireNonBlank(title, "Название расписания не может быть пустым");
        String normalizedCron = requireNonBlank(cronExpression, "Cron-выражение не может быть пустым");
        String normalizedPrompt = requireNonBlank(promptTemplate, "Шаблон промпта не может быть пустым");
        int resolvedPeriodHours = periodHours == null ? Schedule.DEFAULT_PERIOD_HOURS : validatePeriodHours(periodHours);

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new InvalidScheduleRequestException("Пользователь не найден: " + userId));

        ChatSession originSession = originSessionId == null ? null
                : chatSessionRepository.findByIdAndUserId(originSessionId, userId)
                        .orElseThrow(() -> new InvalidScheduleRequestException("Исходный диалог не найден"));
        Set<McpServer> mcpServers = resolveMcpServers(userId, mcpServerIds);

        Schedule schedule = Schedule.builder()
                .user(user)
                .title(normalizedTitle)
                .cronExpression(normalizedCron)
                .isActive(true)
                .promptTemplate(normalizedPrompt)
                .periodHours(resolvedPeriodHours)
                .mcpServers(mcpServers)
                .originSession(originSession)
                .build();

        Instant nextRun = scheduleCalculator.nextRun(schedule, Instant.now());
        if (nextRun == null) {
            throw new InvalidScheduleCronException(null, "cron expression has no future run");
        }
        schedule.setNextRunAt(nextRun);

        return scheduleRepository.save(schedule);
    }

    @Transactional
    public void attachOriginSession(Long userId, Long scheduleId, Long sessionId) {
        requireUserId(userId);
        requireScheduleId(scheduleId);
        if (sessionId == null) {
            return;
        }
        Schedule schedule = scheduleRepository.findByIdAndUserId(scheduleId, userId)
                .orElseThrow(() -> new ScheduleNotFoundException(scheduleId));
        chatSessionRepository.findByIdAndUserId(sessionId, userId).ifPresent(schedule::setOriginSession);
        scheduleRepository.save(schedule);
    }

    @Transactional(readOnly = true)
    public List<Schedule> listActiveSchedules(Long userId) {
        requireUserId(userId);
        return scheduleRepository.findByUserIdAndIsActiveTrueAndDeletedAtIsNullOrderByNextRunAtAscIdAsc(userId);
    }

    @Transactional(readOnly = true)
    public Schedule getSchedule(Long userId, Long scheduleId) {
        requireUserId(userId);
        requireScheduleId(scheduleId);
        return scheduleRepository.findByIdAndUserId(scheduleId, userId)
                .filter(schedule -> schedule.getDeletedAt() == null)
                .orElseThrow(() -> new ScheduleNotFoundException(scheduleId));
    }

    @Transactional(readOnly = true)
    public List<Schedule> listSchedules(Long userId) {
        requireUserId(userId);
        return scheduleRepository.findByUserIdAndDeletedAtIsNullOrderByNextRunAtAscIdAsc(userId);
    }

    @Transactional
    public Schedule deleteSchedule(Long userId, Long scheduleId) {
        requireUserId(userId);
        requireScheduleId(scheduleId);
        Schedule schedule = scheduleRepository.findByIdAndUserId(scheduleId, userId)
                .orElseThrow(() -> new ScheduleNotFoundException(scheduleId));
        if (schedule.getDeletedAt() != null) {
            return schedule;
        }
        schedule.setActive(false);
        schedule.setDeletedAt(Instant.now());
        schedule.setNextRunAt(null);
        schedule.setLockedUntil(null);
        return scheduleRepository.save(schedule);
    }

    @Transactional
    public Schedule updateSchedule(
            Long userId,
            Long scheduleId,
            String title,
            String cronExpression,
            String promptTemplate,
            Boolean isActive,
            Collection<Long> mcpServerIds
    ) {
        return updateSchedule(userId, scheduleId, title, cronExpression, promptTemplate, isActive, mcpServerIds, null);
    }

    @Transactional
    public Schedule updateSchedule(
            Long userId,
            Long scheduleId,
            String title,
            String cronExpression,
            String promptTemplate,
            Boolean isActive,
            Collection<Long> mcpServerIds,
            Integer periodHours
    ) {
        requireUserId(userId);
        requireScheduleId(scheduleId);

        Schedule schedule = scheduleRepository.findByIdAndUserId(scheduleId, userId)
                .orElseThrow(() -> new ScheduleNotFoundException(scheduleId));
        if (schedule.getDeletedAt() != null) {
            throw new ScheduleNotFoundException(scheduleId);
        }

        boolean cronChanged = false;
        boolean reactivating = false;

        if (title != null) {
            schedule.setTitle(requireNonBlank(title, "Название расписания не может быть пустым"));
        }

        if (promptTemplate != null) {
            schedule.setPromptTemplate(requireNonBlank(promptTemplate, "Шаблон промпта не может быть пустым"));
        }

        if (cronExpression != null) {
            String normalizedCron = cronExpression.trim();
            if (normalizedCron.isEmpty()) {
                throw new InvalidScheduleCronException(schedule.getId(), "Cron-выражение не может быть пустым");
            }
            schedule.setCronExpression(normalizedCron);
            cronChanged = true;
        }

        if (isActive != null) {
            reactivating = isActive && !schedule.isActive();
            schedule.setActive(isActive);
        }

        if (cronChanged || reactivating) {
            Instant nextRun = scheduleCalculator.nextRun(schedule, Instant.now());
            if (nextRun == null) {
                throw new InvalidScheduleCronException(schedule.getId(), "cron expression has no future run");
            }
            if (schedule.isActive()) {
                schedule.setNextRunAt(nextRun);
            }
        }

        if (mcpServerIds != null) {
            if (mcpServerIds.isEmpty()) {
                throw new InvalidMcpServerException(schedule.getId(), "В расписании должен быть хотя бы один MCP-сервер");
            }
            Set<McpServer> resolved = resolveMcpServers(userId, mcpServerIds);
            schedule.setMcpServers(resolved);
        }

        if (periodHours != null) {
            schedule.setPeriodHours(validatePeriodHours(periodHours));
        }

        return scheduleRepository.save(schedule);
    }

    private int validatePeriodHours(int periodHours) {
        if (periodHours < 1 || periodHours > Schedule.MAX_PERIOD_HOURS) {
            throw new InvalidScheduleRequestException(
                    "Период сводки должен быть от 1 до " + Schedule.MAX_PERIOD_HOURS + " часов");
        }
        return periodHours;
    }

    private Set<McpServer> resolveMcpServers(Long userId, Collection<Long> mcpServerIds) {
        if (mcpServerIds == null || mcpServerIds.isEmpty()) {
            return new HashSet<>();
        }
        Set<Long> uniqueIds = new LinkedHashSet<>();
        for (Long id : mcpServerIds) {
            if (id == null) {
                throw new InvalidMcpServerException("Некорректный ID MCP-сервера: null");
            }
            uniqueIds.add(id);
        }

        List<McpServer> found = mcpServerRepository.findByUserIdAndIdIn(userId, uniqueIds);
        if (found.size() != uniqueIds.size()) {
            Set<Long> foundIds = found.stream()
                    .map(McpServer::getId)
                    .collect(Collectors.toSet());
            List<Long> missing = uniqueIds.stream()
                    .filter(id -> !foundIds.contains(id))
                    .toList();
            throw new InvalidMcpServerException("MCP-серверы не найдены или не принадлежат пользователю: " + missing);
        }
        return new HashSet<>(found);
    }

    private void requireUserId(Long userId) {
        if (userId == null) {
            throw new InvalidScheduleRequestException("Идентификатор пользователя не может быть пустым");
        }
    }

    private void requireScheduleId(Long scheduleId) {
        if (scheduleId == null) {
            throw new InvalidScheduleRequestException("Идентификатор расписания не может быть пустым");
        }
    }

    private String requireNonBlank(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new InvalidScheduleRequestException(message);
        }
        return value.trim();
    }
}
