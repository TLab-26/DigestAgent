package com.digest.agent.embedding;

import com.digest.agent.domain.exception.EmbeddingOperationException.Code;
import com.digest.agent.domain.exception.EmbeddingOperationException;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLException;

@Slf4j
@Component
public class OpenRouterEmbeddingClient {

    private static final String FREE_SUFFIX = ":free";
    private static final String BASE_MODEL = "nvidia/nemotron-3.5-embed-1b";
    private static final String BF16_SUFFIX = "-bf16";
    private static final Set<String> SUPPORTED_MODELS = Set.of(BASE_MODEL, BASE_MODEL + FREE_SUFFIX);
    private static final int MODEL_DIMENSION = 2048;
    private static final int INDEX_DIMENSION = 1024;
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration REQUEST_BUDGET = Duration.ofSeconds(25);
    private static final Duration DEFAULT_PAUSE = Duration.ofSeconds(60);
    private static final Set<String> BUDGET_LIMITS = Set.of(
            "openrouter_guardrail_budget", "openrouter_workspace_budget", "openrouter_key_limit");

    private static final Duration CONFIGURATION_PAUSE = Duration.ofMinutes(15);
    private String lastUnavailableReason;

    private final JsonMapper jsonMapper;
    private final EmbeddingProviderState providerState;
    private final HttpClient httpClient;
    private final URI uri;
    private final String apiKey;
    private final String model;
    private final String configId;

    public OpenRouterEmbeddingClient(
            JsonMapper jsonMapper,
            EmbeddingProviderState providerState,
            @Value("${digest.embedding.base-url}") String baseUrl,
            @Value("${digest.embedding.api-key}") String apiKey,
            @Value("${digest.embedding.model}") String model) {
        this.jsonMapper = jsonMapper;
        this.providerState = providerState;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.uri = endpoint(baseUrl);
        this.apiKey = apiKey;
        this.model = model;
        this.configId = hash(uri + "\n" + model + "\n" + apiKey);
    }

    public synchronized boolean isAvailable() {
        try {
            checkAvailable();
            if (lastUnavailableReason != null) {
                log.info("Запросы Embedding снова разрешены");
                lastUnavailableReason = null;
            }
            return true;
        } catch (EmbeddingOperationException exception) {
            if (!exception.getReason().equals(lastUnavailableReason)) {
                lastUnavailableReason = exception.getReason();
                log.warn("Запросы Embedding приостановлены: {}", lastUnavailableReason);
            }
            return false;
        }
    }

    public List<float[]> embed(List<String> input) {
        if (input.isEmpty()) {
            throw new IllegalArgumentException("Нужен хотя бы один текст для векторизации");
        }
        String body = jsonMapper.writeValueAsString(new Request(model, input, "float"));
        long deadline = System.nanoTime() + REQUEST_BUDGET.toNanos();
        for (int attempt = 0; ; attempt++) {
            checkAvailable();
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                throw unavailable("TIMEOUT", true, false, null);
            }
            try {
                return send(body, input.size(), Duration.ofNanos(Math.min(remaining, REQUEST_TIMEOUT.toNanos())));
            } catch (EmbeddingOperationException exception) {
                if (attempt > 0 || !exception.isRetryable() || exception.isConfigurationFailure()) {
                    throw exception;
                }
                log.debug("Повтор запроса Embedding после {}", exception.getReason());
            }
        }
    }

    private void checkAvailable() {
        if (uri == null || !SUPPORTED_MODELS.contains(model) || apiKey.isBlank() || "demo_key".equals(apiKey)) {
            throw unavailable("CONFIGURATION", false, true, null);
        }
        EmbeddingProviderState.State state = providerState.find(configId);
        if (state.keyBlocked()) {
            throw unavailable("HTTP_401", false, true, null);
        }
        if (state.isPaused(Instant.now())) {
            throw unavailable("PROVIDER_PAUSED", true, true, null);
        }
    }

    private List<float[]> send(String body, int inputSize, Duration timeout) {
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(timeout)
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response;
        long start = System.nanoTime();
        var pending = httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        try {
            response = pending.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException exception) {
            pending.cancel(true);
            throw unavailable("TIMEOUT", true, false, exception);
        } catch (ExecutionException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof SSLException) {
                throw pause("TLS_ERROR", Instant.now().plus(CONFIGURATION_PAUSE), false, cause);
            }
            throw unavailable("CONNECTION", true, false, cause);
        } catch (InterruptedException exception) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw unavailable("INTERRUPTED", true, true, exception);
        }
        log.debug("OpenRouter Embedding ответил {} за {} мс", response.statusCode(),
                Duration.ofNanos(System.nanoTime() - start).toMillis());
        if (response.statusCode() != 200) {
            throw httpFailure(response);
        }
        return parseVectors(response.body(), inputSize);
    }

    private EmbeddingOperationException httpFailure(HttpResponse<String> response) {
        int status = response.statusCode();
        String reason = "HTTP_" + status;
        if (status == 401) {
            return persistRestriction(unavailable(reason, false, true, null), () -> providerState.blockKey(configId));
        }
        Instant now = Instant.now();
        Instant retryAfter = parseRetryAfter(response.headers().firstValue("Retry-After").orElse(""), now);
        JsonNode metadata = status == 402 || status == 403 ? errorMetadata(response.body()) : null;
        String limitSource = metadata == null ? "" : metadata.path("limit_source").asString("");
        if (status == 429 || (status == 402 && "openrouter_in_flight_budget".equals(limitSource))) {
            return pause(reason, retryAfter == null ? now.plus(DEFAULT_PAUSE) : retryAfter, true, null);
        }
        if (status == 402 || status == 404) {
            return pause(reason, retryAfter == null ? now.plus(CONFIGURATION_PAUSE) : retryAfter, false, null);
        }
        if (status == 403 && BUDGET_LIMITS.contains(limitSource)) {
            Instant reset = parseInstant(metadata.path("resets_at").asString(""));
            if (reset != null && reset.isAfter(now)) {
                return pause(reason, reset, true, null);
            }
        }
        if (status >= 500 && status < 600 && retryAfter != null) {
            return pause(reason, retryAfter, true, null);
        }
        return unavailable(reason, status == 408 || status >= 500 && status < 600, false, null);
    }

    private EmbeddingOperationException pause(String reason, Instant until, boolean retryable, Throwable cause) {
        return persistRestriction(unavailable(reason, retryable, true, cause), () -> providerState.pause(configId, until));
    }

    private EmbeddingOperationException persistRestriction(EmbeddingOperationException failure, Runnable write) {
        try {
            write.run();
        } catch (DataAccessException storageFailure) {
            failure.addSuppressed(storageFailure);
            log.error("Не удалось сохранить ограничение Embedding {}: {}", failure.getReason(),
                    storageFailure.getClass().getSimpleName());
        }
        return failure;
    }

    private JsonNode errorMetadata(String body) {
        try {
            JsonNode root = jsonMapper.readTree(body);
            return root == null ? null : root.path("error").path("metadata");
        } catch (JacksonException exception) {
            return null;
        }
    }

    private List<float[]> parseVectors(String body, int inputSize) {
        try {
            JsonNode root = jsonMapper.readTree(body);
            if (root == null) {
                throw invalid();
            }
            String responseModel = root.path("model").asString("");
            boolean matchingModel = matchesModel(responseModel);
            JsonNode data = root.path("data");
            if (!matchingModel || root.hasNonNull("error") || !data.isArray() || data.size() != inputSize) {
                throw invalid();
            }
            float[][] vectors = new float[inputSize][];
            for (JsonNode item : data) {
                JsonNode indexNode = item.path("index");
                int index = indexNode.asInt(-1);
                if (!indexNode.isIntegralNumber() || !indexNode.canConvertToInt()
                        || index < 0 || index >= inputSize || vectors[index] != null) {
                    throw invalid();
                }
                vectors[index] = normalize(item.path("embedding"));
            }
            JsonNode tokens = root.path("usage").path("prompt_tokens");
            if (tokens.isIntegralNumber() && tokens.canConvertToLong() && tokens.asLong() >= 0) {
                log.debug("OpenRouter Embedding: {} входных токенов", tokens.asLong());
            }
            return Arrays.asList(vectors);
        } catch (JacksonException exception) {
            throw invalid();
        }
    }

    private float[] normalize(JsonNode embedding) {
        if (!embedding.isArray() || embedding.size() != MODEL_DIMENSION) {
            throw invalid();
        }
        double[] values = new double[INDEX_DIMENSION];
        double max = 0;
        for (int index = 0; index < MODEL_DIMENSION; index++) {
            JsonNode node = embedding.get(index);
            double value = node.asDouble();
            if (!node.isNumber() || !Double.isFinite(value)) {
                throw invalid();
            }
            if (index < INDEX_DIMENSION) {
                values[index] = value;
                max = Math.max(max, Math.abs(value));
            }
        }
        if (max == 0) {
            throw invalid();
        }
        double squared = 0;
        for (double value : values) {
            double scaled = value / max;
            squared += scaled * scaled;
        }
        double length = Math.sqrt(squared);
        float[] normalized = new float[INDEX_DIMENSION];
        for (int index = 0; index < INDEX_DIMENSION; index++) {
            normalized[index] = (float) (values[index] / max / length);
        }
        return normalized;
    }

    private Instant parseRetryAfter(String value, Instant now) {
        try {
            long seconds = Long.parseLong(value.strip());
            return seconds < 0 ? null : now.plusSeconds(seconds);
        } catch (NumberFormatException exception) {
            try {
                Instant date = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
                return date.isBefore(now) ? null : date;
            } catch (DateTimeException invalidDate) {
                return null;
            }
        } catch (DateTimeException | ArithmeticException exception) {
            return null;
        }
    }

    private Instant parseInstant(String value) {
        try {
            return Instant.parse(value);
        } catch (DateTimeException exception) {
            return null;
        }
    }

    private boolean matchesModel(String responseModel) {
        if (responseModel.isBlank()) {
            return false;
        }
        String normalized = responseModel.toLowerCase(Locale.ROOT);
        if (normalized.endsWith(FREE_SUFFIX)) {
            normalized = normalized.substring(0, normalized.length() - FREE_SUFFIX.length());
        }
        if (normalized.endsWith(BF16_SUFFIX)) {
            normalized = normalized.substring(0, normalized.length() - BF16_SUFFIX.length());
        }
        return BASE_MODEL.equals(normalized);
    }

    private EmbeddingOperationException invalid() {
        return new EmbeddingOperationException(Code.INVALID_EMBEDDING, "INVALID_EMBEDDING", false, false, null);
    }

    private EmbeddingOperationException unavailable(String reason, boolean retryable,
                                                    boolean configurationFailure, Throwable cause) {
        return new EmbeddingOperationException(Code.EMBEDDING_UNAVAILABLE, reason, retryable,
                configurationFailure, cause);
    }

    private URI endpoint(String baseUrl) {
        try {
            URI base = URI.create(baseUrl);
            if (base.getHost() == null || base.getUserInfo() != null || base.getQuery() != null
                    || base.getFragment() != null
                    || !("http".equals(base.getScheme()) || "https".equals(base.getScheme()))) {
                return null;
            }
            return URI.create(baseUrl.replaceFirst("/+$", "") + "/embeddings");
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    static String hash(String content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 недоступен", exception);
        }
    }

    private record Request(String model, List<String> input, @JsonProperty("encoding_format") String encodingFormat) {}
}
