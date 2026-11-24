package com.digest.agent.domain.repository;

import java.time.Instant;
import java.util.List;

public interface DigestChunkSearch {

    Result search(Long userId, Instant from, Instant until, String vector);

    record Result(boolean partial, List<Match> matches) {}

    record Match(Long digestId, String title, Instant createdAt, int chunkIndex, String text,
                 double score, Long scheduleId, String scheduleTitle) {}
}
