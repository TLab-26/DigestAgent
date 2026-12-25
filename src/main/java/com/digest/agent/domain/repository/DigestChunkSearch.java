package com.digest.agent.domain.repository;

import java.time.Instant;
import java.util.List;

public interface DigestChunkSearch {

    default Result search(Long userId, Instant from, Instant until, String vector) {
        return search(userId, from, until, vector, null);
    }

    Result search(Long userId, Instant from, Instant until, String vector, Long scheduleId);

    record Result(boolean partial, List<Match> matches) {}

    record Match(Long digestId, String title, Instant createdAt, int chunkIndex, String text,
                 double score, Long scheduleId, String scheduleTitle) {}
}
