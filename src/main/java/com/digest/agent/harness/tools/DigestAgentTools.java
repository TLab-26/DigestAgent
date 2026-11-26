package com.digest.agent.harness.tools;

import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.repository.McpServerRepository;
import com.digest.agent.domain.repository.UserRepository;
import com.digest.agent.mcp.McpRegistrationService;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

import java.util.List;

/**
 * Внутренние инструменты Agent Harness, доступные модели через Spring AI {@code @Tool}.
 */
@Component
@RequiredArgsConstructor
public class DigestAgentTools {

    public static final String CTX_USER_ID = "userId";
    public static final String CTX_TIMEZONE = "timezone";

    private final McpServerRepository mcpServerRepository;
    private final UserRepository userRepository;
    private final TransactionOperations transactionOperations;
    private final McpRegistrationService mcpRegistrationService;

    @Tool(name = "register_mcp_server",
            description = "Подключает MCP-источник по явно указанному пользователем URL. Вызывай только по просьбе подключить этот источник.")
    public String registerMcpServer(
            @ToolParam(description = "Краткое название источника") String name,
            @ToolParam(description = "Полный HTTP(S) URL MCP-эндпоинта, указанный пользователем") String url,
            ToolContext toolContext) {
        var server = mcpRegistrationService.register(requireUserId(toolContext), name, url);
        return "Источник %s [id=%d], статус: %s.".formatted(server.getName(), server.getId(), server.getStatus());
    }

    @Tool(name = "list_mcp_servers",
          description = "Возвращает список подключённых пользователем MCP-серверов источников данных и их статусы")
    public String listMcpServers(ToolContext toolContext) {
        Long userId = requireUserId(toolContext);
        List<McpServer> servers = mcpServerRepository.findByUserIdOrderByCreatedAtAsc(userId);
        if (servers.isEmpty()) {
            return "Подключённых MCP-серверов пока нет.";
        }
        StringBuilder sb = new StringBuilder("Подключённые MCP-серверы:\n");
        for (McpServer server : servers) {
            sb.append("- [id=").append(server.getId()).append("] ")
                    .append(server.getName())
                    .append(" (").append(server.getUrl()).append(") — статус: ")
                    .append(server.getStatus())
                    .append('\n');
        }
        return sb.toString();
    }

    @Tool(name = "save_user_preference",
            description = "Сохраняет важный факт о пользователе (предпочтения, стек технологий, имя, город) в профиль для будущих диалогов. Вызывай ТОЛЬКО если узнал что-то действительно новое и важное.")
    public String saveUserPreference(
            @ToolParam(description = "Краткий факт о пользователе, например: 'Пишет на Java', 'Любит краткие ответы', 'Не любит длинные тире'") String fact,
            ToolContext toolContext) {

        Long userId = requireUserId(toolContext);

        transactionOperations.executeWithoutResult(status -> {
            User user = userRepository.findById(userId).orElseThrow();
            String profile = user.getProfileSummary();

            profile = (profile == null || profile.isEmpty()) ? fact : profile + "\n- " + fact;

            user.setProfileSummary(profile);
            userRepository.save(user);
        });

        return "Добавленный в память факт: " + fact;
    }

    private Long requireUserId(ToolContext toolContext) {
        if (toolContext == null || !toolContext.getContext().containsKey(CTX_USER_ID)) {
            throw new IllegalStateException("В ToolContext отсутствует userId");
        }
        Object raw = toolContext.getContext().get(CTX_USER_ID);
        if (raw instanceof Number number) {
            return number.longValue();
        }
        throw new IllegalStateException("Некорректный тип userId в ToolContext: " + raw);
    }
}
