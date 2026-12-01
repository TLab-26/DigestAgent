package com.digest.agent.domain.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.ColumnTransformer;

import java.time.Instant;

@Entity
@Table(name = "digest_chunks", uniqueConstraints = {
    @UniqueConstraint(name = "uk_digest_chunks_digest_chunk", columnNames = {"digest_id", "chunk_index"})
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@EqualsAndHashCode(of = "id")
@ToString(exclude = {"digest", "user"})
public class DigestChunk {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "digest_id", nullable = false)
    private Digest digest;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "chunk_index", nullable = false)
    private Integer chunkIndex;

    @Column(name = "chunk_text", nullable = false, columnDefinition = "text")
    private String chunkText;

    /**
     * Векторное представление чанка (vector(1024)).
     * Хранится в строковом формате '[0.123, -0.456, ...]' с приведением ?::vector.
     */
    @Column(name = "embedding", nullable = false, columnDefinition = "vector(1024)")
    @ColumnTransformer(write = "?::vector")
    private String embedding;

    @Builder.Default
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    /**
     * Устанавливает эмбеддинг из массива float.
     */
    public void setEmbeddingFromFloats(float[] vector) {
        embedding = toVectorLiteral(vector);
    }

    public static String toVectorLiteral(float[] vector) {
        if (vector == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(",");
            }
            sb.append(vector[i]);
        }
        sb.append("]");
        return sb.toString();
    }

    /**
     * Преобразует строковый вектор обратно в массив float[].
     */
    public float[] getEmbeddingAsFloats() {
        if (this.embedding == null || this.embedding.length() < 2) {
            return new float[0];
        }
        String clean = this.embedding.replace("[", "").replace("]", "").trim();
        if (clean.isEmpty()) {
            return new float[0];
        }
        String[] parts = clean.split(",");
        float[] result = new float[parts.length];
        for (int i = 0; i < parts.length; i++) {
            result[i] = Float.parseFloat(parts[i].trim());
        }
        return result;
    }
}
