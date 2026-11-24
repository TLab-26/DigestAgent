package com.digest.agent.embedding;

import com.digest.agent.domain.entity.DigestChunk;
import com.digest.agent.domain.exception.EmbeddingOperationException;
import com.digest.agent.domain.repository.DigestChunkRepository;
import com.digest.agent.service.DigestService;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

@Service
@RequiredArgsConstructor
public class DigestHistoryService {

    private static final String PARTIAL_MESSAGE = "Часть сводок за этот период пока недоступна для поиска.";

    private final OpenRouterEmbeddingClient embeddingClient;
    private final EmbeddingText embeddingText;
    private final DigestChunkRepository chunkRepository;

    public Result search(Long userId, ZoneId zone, String query, LocalDate from, LocalDate until) {
        try {
            String input = EmbeddingText.QUERY_PREFIX + query;
            var vector = new DigestChunk();
            vector.setEmbeddingFromFloats(embeddingClient.embed(List.of(input)).getFirst());
            var result = chunkRepository.search(userId, startOfDay(from, zone), startOfDay(until, zone),
                    vector.getEmbedding());
            List<Match> matches = result.matches().stream()
                    .map(match -> new Match(match.digestId(), DigestService.DIGEST_PATH + "/" + match.digestId(),
                            match.title(), match.createdAt(), match.chunkIndex(), match.text(), match.score(),
                            match.scheduleId(), match.scheduleTitle()))
                    .toList();
            return new Result(result.partial() ? "partial" : "ok", from, until, matches,
                    result.partial() ? PARTIAL_MESSAGE : null);
        } catch (DataAccessException exception) {
            throw new EmbeddingOperationException(EmbeddingOperationException.Code.STORAGE_ERROR, "STORAGE_ERROR",
                    exception instanceof TransientDataAccessException, false, exception);
        }
    }

    public boolean isValidQuery(String query) {
        return query != null && !query.isBlank() && embeddingText.countTokens(query) <= EmbeddingText.CHUNK_TOKENS;
    }

    private Instant startOfDay(LocalDate date, ZoneId zone) {
        return date == null ? null : date.atStartOfDay(zone).toInstant();
    }

    public record Result(String status, LocalDate from, LocalDate until, List<Match> matches,
                         @JsonInclude(JsonInclude.Include.NON_NULL) String message) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Match(Long digestId, String digestPath, String title, Instant createdAt, int chunkIndex,
                        String text, double score, Long scheduleId, String scheduleTitle) {}
}
