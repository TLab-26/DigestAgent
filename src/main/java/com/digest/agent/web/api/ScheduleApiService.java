package com.digest.agent.web.api;

import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.entity.Schedule;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.repository.ScheduleRepository;
import com.digest.agent.service.UserService;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Service
public class ScheduleApiService {

    private final ScheduleRepository scheduleRepository;
    private final UserService userService;

    public ScheduleApiService(ScheduleRepository scheduleRepository, UserService userService) {
        this.scheduleRepository = scheduleRepository;
        this.userService = userService;
    }

    @Transactional(readOnly = true)
    public ApiDtos.PageDto<ApiDtos.ScheduleDto> list(Integer limit, String cursor) {
        int size = ChatApiService.limit(limit);
        Long cursorId = ChatApiService.cursor(cursor);
        User user = userService.getDefaultUser();
        var pageLimit = Limit.of(size + 1);
        List<Schedule> found = cursorId == null
                ? scheduleRepository.findByUserIdAndDeletedAtIsNullOrderByIdDesc(user.getId(), pageLimit)
                : scheduleRepository.findByUserIdAndDeletedAtIsNullAndIdLessThanOrderByIdDesc(user.getId(), cursorId, pageLimit);
        boolean hasNext = found.size() > size;
        List<Schedule> page = hasNext ? found.subList(0, size) : found;
        List<ApiDtos.ScheduleDto> items = new ArrayList<>(page.size());
        for (Schedule schedule : page) {
            items.add(toDto(schedule, user));
        }
        String next = hasNext && !page.isEmpty() ? page.get(page.size() - 1).getId().toString() : null;
        return new ApiDtos.PageDto<>(items, next);
    }

    @Transactional(readOnly = true)
    public ApiDtos.ScheduleDto get(Long scheduleId) {
        User user = userService.getDefaultUser();
        Schedule schedule = scheduleRepository.findByIdAndUserId(scheduleId, user.getId())
                .orElseThrow(() -> ApiException.notFound("SCHEDULE_NOT_FOUND", "Подписка не найдена."));
        return toDto(schedule, user);
    }

    private ApiDtos.ScheduleDto toDto(Schedule schedule, User user) {
        List<ApiDtos.SourceDto> sources = schedule.getMcpServers().stream()
                .sorted(Comparator.comparing(McpServer::getId))
                .map(server -> new ApiDtos.SourceDto(server.getId().toString(), server.getName(),
                        server.getUrl(), server.getStatus().name()))
                .toList();
        String state = schedule.getDeletedAt() != null
                ? "deleted"
                : schedule.isActive() ? "active" : "paused";
        ApiDtos.ScheduleErrorDto lastError = schedule.getLastErrorAt() == null ? null
                : new ApiDtos.ScheduleErrorDto(
                        schedule.getLastErrorCode() == null
                                ? "DIGEST_GENERATION_FAILED" : schedule.getLastErrorCode(),
                        schedule.getLastErrorMessage() == null
                                ? "Не удалось получить данные источников."
                                : schedule.getLastErrorMessage(),
                        schedule.getLastErrorAt());
        return new ApiDtos.ScheduleDto(schedule.getId().toString(), schedule.getTitle(), state,
                schedule.getCronExpression(), user.getTimezone(), schedule.getPromptTemplate(),
                sources, schedule.getLastRunAt(),
                "active".equals(state) ? schedule.getNextRunAt() : null,
                lastError, schedule.getCreatedAt(),
                schedule.getOriginSession() == null ? null : schedule.getOriginSession().getId().toString());
    }
}
