package com.digest.agent.service;

import com.digest.agent.domain.entity.Digest;
import com.digest.agent.domain.entity.Schedule;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.repository.ChatMessageRepository;
import com.digest.agent.domain.repository.ChatSessionRepository;
import com.digest.agent.domain.repository.DigestChunkRepository;
import com.digest.agent.domain.repository.DigestRepository;
import com.digest.agent.embedding.DigestIndexWorker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

@Service
@Slf4j
@RequiredArgsConstructor
public class DigestService {

    private final DigestRepository digestRepository;
    private final DigestChunkRepository chunkRepository;
    private final DigestIndexWorker indexWorker;
    private final ChatSessionRepository chatSessionRepository;
    private final ChatMessageRepository messageRepository;

    @Transactional
    public Digest save(User user, Schedule schedule, String title, String content) {
        if (schedule != null && !Objects.equals(schedule.getUser().getId(), user.getId())) {
            throw new IllegalArgumentException("Расписание принадлежит другому пользователю");
        }
        Instant createdAt = publicationTime(schedule);
        Digest saved = digestRepository.save(Digest.builder()
                .user(user)
                .schedule(schedule)
                .title(title)
                .content(content)
                .createdAt(createdAt)
                .build());
        if (schedule != null && schedule.getOriginSession() != null) {
            chatSessionRepository.touch(schedule.getOriginSession().getId(), createdAt);
        }
        indexAfterCommit(saved.getId(), user.getId());
        return saved;
    }

    private Instant publicationTime(Schedule schedule) {
        Instant now = Instant.now();
        if (schedule == null || schedule.getOriginSession() == null) {
            return now;
        }
        Long sessionId = schedule.getOriginSession().getId();
        Instant last = newest(messageRepository.findLastCreatedAt(sessionId),
                digestRepository.findLastCreatedAtForSession(sessionId));
        if (last == null || now.isAfter(last)) {
            return now;
        }
        return last.plusNanos(1_000);
    }

    private static Instant newest(Instant first, Instant second) {
        if (first == null) {
            return second;
        }
        if (second == null) {
            return first;
        }
        return first.isAfter(second) ? first : second;
    }

    @Transactional
    public Optional<Digest> update(Long digestId, Long userId, String title, String content) {
        return digestRepository.findForUpdate(digestId, userId).map(digest -> {
            digest.setTitle(title);
            if (!digest.getContent().equals(content)) {
                chunkRepository.deleteByDigestId(digestId);
                digest.setContent(content);
                digest.setIndexedContentHash(null);
                digest.setIndexErrorCode(null);
                digest.setIndexRetryAfter(null);
                indexAfterCommit(digestId, userId);
            }
            return digest;
        });
    }

    @Transactional(readOnly = true)
    public Optional<Digest> find(Long digestId, Long userId) {
        return digestRepository.findByIdAndUserId(digestId, userId);
    }

    private void indexAfterCommit(Long digestId, Long userId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    indexWorker.submit(digestId, userId);
                } catch (RuntimeException exception) {
                    log.warn("Не удалось поставить сводку {} на индексацию, её подберёт фоновая проверка",
                            digestId);
                }
            }
        });
    }
}
