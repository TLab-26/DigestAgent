package com.digest.agent.scheduler;

import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.entity.Schedule;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.exception.InvalidScheduleCronException;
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
    private final ScheduleCalculator scheduleCalculator;

    @Transactional
    public Schedule createSchedule(
            Long userId,
            String title,
            String cronExpression,
            String promptTemplate,
            Collection<Long> mcpServerIds
    ) {
        if (userId == null) {
            throw new IllegalArgumentException("Идентификатор пользователя не может быть пустым");
        }
        String normalizedTitle = requireNonBlank(title, "Название расписания не может быть пустым");
        String normalizedCron = requireNonBlank(cronExpression, "Cron-выражение не может быть пустым");
        String normalizedPrompt = requireNonBlank(promptTemplate, "Шаблон промпта не может быть пустым");

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("Пользователь не найден: " + userId));

        Set<McpServer> mcpServers = resolveMcpServers(userId, mcpServerIds);

        Schedule schedule = Schedule.builder()
                .user(user)
                .title(normalizedTitle)
                .cronExpression(normalizedCron)
                .isActive(true)
                .promptTemplate(normalizedPrompt)
                .mcpServers(mcpServers)
                .build();

        Instant nextRun = scheduleCalculator.nextRun(schedule, Instant.now());
        if (nextRun == null) {
            throw new InvalidScheduleCronException(null, "cron expression has no future run");
        }
        schedule.setNextRunAt(nextRun);

        return scheduleRepository.save(schedule);
    }

    @Transactional(readOnly = true)
    public List<Schedule> listActiveSchedules(Long userId) {
        if (userId == null) {
            throw new IllegalArgumentException("Идентификатор пользователя не может быть пустым");
        }
        return scheduleRepository.findByUserIdAndIsActiveTrueOrderByNextRunAtAscIdAsc(userId);
    }

    @Transactional(readOnly = true)
    public Schedule getSchedule(Long userId, Long scheduleId) {
        if (userId == null) {
            throw new IllegalArgumentException("Идентификатор пользователя не может быть пустым");
        }
        if (scheduleId == null) {
            throw new IllegalArgumentException("Идентификатор расписания не может быть пустым");
        }
        return scheduleRepository.findByIdAndUserId(scheduleId, userId)
                .orElseThrow(() -> new IllegalArgumentException("Расписание не найдено: " + scheduleId));
    }

    @Transactional(readOnly = true)
    public List<Schedule> listSchedules(Long userId) {
        if (userId == null) {
            throw new IllegalArgumentException("Идентификатор пользователя не может быть пустым");
        }
        return scheduleRepository.findByUserIdOrderByNextRunAtAscIdAsc(userId);
    }

    @Transactional
    public Schedule deleteSchedule(Long userId, Long scheduleId) {
        if (userId == null) {
            throw new IllegalArgumentException("Идентификатор пользователя не может быть пустым");
        }
        if (scheduleId == null) {
            throw new IllegalArgumentException("Идентификатор расписания не может быть пустым");
        }
        Schedule schedule = scheduleRepository.findByIdAndUserId(scheduleId, userId)
                .orElseThrow(() -> new IllegalArgumentException("Расписание не найдено: " + scheduleId));
        if (!schedule.isActive()) {
            return schedule;
        }
        schedule.setActive(false);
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
        if (userId == null) {
            throw new IllegalArgumentException("Идентификатор пользователя не может быть пустым");
        }
        if (scheduleId == null) {
            throw new IllegalArgumentException("Идентификатор расписания не может быть пустым");
        }

        Schedule schedule = scheduleRepository.findByIdAndUserId(scheduleId, userId)
                .orElseThrow(() -> new IllegalArgumentException("Расписание не найдено: " + scheduleId));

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
                throw new InvalidScheduleCronException(schedule.getId(), "cron expression is blank");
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
                throw new IllegalArgumentException("В расписании должен быть хотя бы один MCP-сервер");
            }
            Set<McpServer> resolved = resolveMcpServers(userId, mcpServerIds);
            schedule.setMcpServers(resolved);
        }

        return scheduleRepository.save(schedule);
    }

    private Set<McpServer> resolveMcpServers(Long userId, Collection<Long> mcpServerIds) {
        if (mcpServerIds == null || mcpServerIds.isEmpty()) {
            return new HashSet<>();
        }
        Set<Long> uniqueIds = new LinkedHashSet<>();
        for (Long id : mcpServerIds) {
            if (id == null) {
                throw new IllegalArgumentException("Некорректный ID MCP-сервера: null");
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
            throw new IllegalArgumentException("MCP-серверы не найдены или не принадлежат пользователю: " + missing);
        }
        return new HashSet<>(found);
    }

    private String requireNonBlank(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
        return value.trim();
    }
}
