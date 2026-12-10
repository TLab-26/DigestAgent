package com.digest.agent.web.api;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/sessions")
public class ChatApiController {

    private final ChatApiService chatApiService;

    public ChatApiController(ChatApiService chatApiService) {
        this.chatApiService = chatApiService;
    }

    public record CreateSessionRequest(String title) {
    }

    public record SendMessageRequest(String content) {
    }

    @PostMapping
    public ResponseEntity<ApiDtos.SessionDto> create(@RequestBody(required = false) CreateSessionRequest request) {
        String title = request == null ? null : request.title();
        return ResponseEntity.status(HttpStatus.CREATED).body(chatApiService.createSession(title));
    }

    @GetMapping
    public ApiDtos.PageDto<ApiDtos.SessionDto> list(
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor) {
        return chatApiService.listSessions(limit, cursor);
    }

    @GetMapping("/{sessionId}")
    public ApiDtos.SessionDto get(@PathVariable Long sessionId) {
        return chatApiService.getSession(sessionId);
    }

    @PostMapping("/{sessionId}/requests")
    public ResponseEntity<ApiDtos.ChatRequestDto> send(@PathVariable Long sessionId,
                                                       @RequestBody(required = false) SendMessageRequest request) {
        String content = request == null ? null : request.content();
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(chatApiService.sendRequest(sessionId, content));
    }

    @GetMapping("/{sessionId}/requests/{requestId}")
    public ApiDtos.ChatRequestDto request(@PathVariable Long sessionId, @PathVariable UUID requestId) {
        return chatApiService.requestStatus(sessionId, requestId);
    }

    @GetMapping("/{sessionId}/messages")
    public ApiDtos.HistoryPageDto messages(@PathVariable Long sessionId,
                                           @RequestParam(required = false) String beforeSequence,
                                           @RequestParam(required = false) String afterSequence,
                                           @RequestParam(required = false) Integer limit) {
        return chatApiService.history(sessionId,
                sequence(beforeSequence, "beforeSequence", false),
                sequence(afterSequence, "afterSequence", true),
                limit);
    }

    private Long sequence(String raw, String field, boolean allowZero) {
        if (raw == null) {
            return null;
        }
        try {
            long value = Long.parseLong(raw);
            if (value < 0 || (!allowZero && value == 0)) {
                throw new NumberFormatException();
            }
            return value;
        } catch (NumberFormatException exception) {
            throw ApiException.validation(field, allowZero
                    ? "Укажите 0 или положительный int64."
                    : "Укажите положительный int64.");
        }
    }
}
