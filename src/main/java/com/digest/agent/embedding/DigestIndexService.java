package com.digest.agent.embedding;

import com.digest.agent.domain.entity.Digest;
import com.digest.agent.domain.entity.DigestChunk;
import com.digest.agent.domain.exception.EmbeddingOperationException;
import com.digest.agent.domain.repository.DigestChunkRepository;
import com.digest.agent.domain.repository.DigestRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Service
public class DigestIndexService {

    private final DigestRepository digestRepository;
    private final DigestChunkRepository chunkRepository;
    private final TransactionOperations transactions;
    private final OpenRouterEmbeddingClient embeddingClient;
    private final EmbeddingText embeddingText;
    private final long pollDelayMs;

    public DigestIndexService(DigestRepository digestRepository, DigestChunkRepository chunkRepository,
                              TransactionOperations transactions, OpenRouterEmbeddingClient embeddingClient,
                              EmbeddingText embeddingText,
                              @Value("${digest.embedding.poll-delay-ms:60000}") long pollDelayMs) {
        this.digestRepository = digestRepository;
        this.chunkRepository = chunkRepository;
        this.transactions = transactions;
        this.embeddingClient = embeddingClient;
        this.embeddingText = embeddingText;
        this.pollDelayMs = pollDelayMs;
    }

    public void index(Long digestId, Long userId) {
        Snapshot snapshot = transactions.execute(status -> load(digestId, userId));
        if (snapshot == null) {
            return;
        }

        List<String> fragments = embeddingText.split(snapshot.content());
        try {
            List<List<Fragment>> batches = batches(fragments, snapshot.savedIndices());
            if (batches.isEmpty()) {
                saveBatch(snapshot, List.of(), List.of(), fragments.size(), true);
            }
            for (int index = 0; index < batches.size(); index++) {
                List<Fragment> batch = batches.get(index);
                List<float[]> vectors = embeddingClient.embed(batch.stream().map(Fragment::input).toList());
                if (!saveBatch(snapshot, batch, vectors, fragments.size(), index == batches.size() - 1)) {
                    return;
                }
            }
        } catch (EmbeddingOperationException exception) {
            if (!exception.isConfigurationFailure()) {
                recordFailure(snapshot, exception);
            }
            throw exception;
        }
    }

    private Snapshot load(Long digestId, Long userId) {
        Optional<Digest> candidate = digestRepository.findIndexableForUpdate(digestId, userId);
        if (candidate.isEmpty()) {
            return null;
        }
        Digest digest = candidate.get();
        if (digest.getIndexedContentHash() != null
                || digest.getIndexErrorCode() != null && (digest.getIndexRetryAfter() == null
                || digest.getIndexRetryAfter().isAfter(Instant.now()))) {
            return null;
        }
        return new Snapshot(digestId, userId, digest.getContent(),
                OpenRouterEmbeddingClient.hash(digest.getContent()),
                new HashSet<>(chunkRepository.findChunkIndices(digestId, userId)));
    }

    private List<List<Fragment>> batches(List<String> fragments, Set<Integer> savedIndices) {
        List<List<Fragment>> batches = new ArrayList<>();
        List<Fragment> batch = new ArrayList<>();
        int tokensInBatch = 0;
        for (int index = 0; index < fragments.size(); index++) {
            if (savedIndices.contains(index)) {
                continue;
            }
            String text = fragments.get(index);
            String input = EmbeddingText.PASSAGE_PREFIX + text;
            int tokens = embeddingText.countTokens(input);
            if (tokens > EmbeddingText.BATCH_TOKENS) {
                throw new EmbeddingOperationException(EmbeddingOperationException.Code.EMBEDDING_UNAVAILABLE,
                        "HTTP_413", false, false, null);
            }
            if (tokensInBatch + tokens > EmbeddingText.BATCH_TOKENS) {
                batches.add(batch);
                batch = new ArrayList<>();
                tokensInBatch = 0;
            }
            batch.add(new Fragment(index, text, input));
            tokensInBatch += tokens;
        }
        if (!batch.isEmpty()) {
            batches.add(batch);
        }
        return batches;
    }

    private boolean saveBatch(Snapshot snapshot, List<Fragment> batch, List<float[]> vectors,
                              int fragmentCount, boolean lastBatch) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            Optional<Digest> current = lockCurrent(snapshot);
            if (current.isEmpty()) {
                return false;
            }
            Digest digest = current.get();
            Set<Integer> savedIndices = new HashSet<>(chunkRepository.findChunkIndices(digest.getId(), snapshot.userId()));
            List<DigestChunk> chunks = new ArrayList<>();
            for (int offset = 0; offset < batch.size(); offset++) {
                Fragment fragment = batch.get(offset);
                if (savedIndices.add(fragment.index())) {
                    DigestChunk chunk = DigestChunk.builder()
                            .digest(digest)
                            .user(digest.getUser())
                            .chunkIndex(fragment.index())
                            .chunkText(fragment.text())
                            .build();
                    chunk.setEmbeddingFromFloats(vectors.get(offset));
                    chunks.add(chunk);
                }
            }
            chunkRepository.saveAll(chunks);
            if (lastBatch && complete(savedIndices, fragmentCount)) {
                digest.setIndexedContentHash(snapshot.hash());
                digest.setIndexErrorCode(null);
                digest.setIndexRetryAfter(null);
            }
            return true;
        }));
    }

    private boolean complete(Set<Integer> indices, int fragmentCount) {
        for (int index = 0; index < fragmentCount; index++) {
            if (!indices.contains(index)) {
                return false;
            }
        }
        return fragmentCount > 0 && indices.size() == fragmentCount;
    }

    private void recordFailure(Snapshot snapshot, EmbeddingOperationException exception) {
        transactions.executeWithoutResult(status -> lockCurrent(snapshot).ifPresent(digest -> {
            digest.setIndexErrorCode(exception.getReason());
            digest.setIndexRetryAfter(exception.isRetryable() ? Instant.now().plusMillis(pollDelayMs) : null);
        }));
    }

    private Optional<Digest> lockCurrent(Snapshot snapshot) {
        return digestRepository.findForUpdate(snapshot.digestId(), snapshot.userId())
                .filter(digest -> digest.getIndexedContentHash() == null
                        && snapshot.hash().equals(OpenRouterEmbeddingClient.hash(digest.getContent())));
    }

    private record Fragment(int index, String text, String input) {}
    private record Snapshot(Long digestId, Long userId, String content, String hash, Set<Integer> savedIndices) {}
}
