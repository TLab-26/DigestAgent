package com.digest.agent.web.api;

import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.repository.McpServerRepository;
import com.digest.agent.service.UserService;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
public class SourceApiService {

    private final McpServerRepository mcpServerRepository;
    private final UserService userService;

    public SourceApiService(McpServerRepository mcpServerRepository, UserService userService) {
        this.mcpServerRepository = mcpServerRepository;
        this.userService = userService;
    }

    public ApiDtos.PageDto<ApiDtos.SourceDto> list(Integer limit, String cursor) {
        int size = ChatApiService.limit(limit);
        Long cursorId = ChatApiService.cursor(cursor);
        User user = userService.getDefaultUser();
        var pageLimit = Limit.of(size + 1);
        List<McpServer> found = cursorId == null
                ? mcpServerRepository.findByUserIdOrderByIdDesc(user.getId(), pageLimit)
                : mcpServerRepository.findByUserIdAndIdLessThanOrderByIdDesc(user.getId(), cursorId, pageLimit);
        boolean hasNext = found.size() > size;
        List<McpServer> page = hasNext ? found.subList(0, size) : found;
        List<ApiDtos.SourceDto> items = new ArrayList<>(page.size());
        for (McpServer server : page) {
            items.add(new ApiDtos.SourceDto(server.getId().toString(), server.getName(),
                    server.getUrl(), server.getStatus().name()));
        }
        String next = hasNext && !page.isEmpty() ? page.get(page.size() - 1).getId().toString() : null;
        return new ApiDtos.PageDto<>(items, next);
    }
}
