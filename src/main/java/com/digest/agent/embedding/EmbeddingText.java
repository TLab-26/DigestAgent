package com.digest.agent.embedding;

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import jakarta.annotation.PreDestroy;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
public class EmbeddingText {

    public static final int CHUNK_TOKENS = 384;
    public static final int BATCH_TOKENS = 4096;
    public static final String PASSAGE_PREFIX = "passage: ";
    public static final String QUERY_PREFIX = "query: ";

    private final HuggingFaceTokenizer tokenizer;

    public EmbeddingText() throws IOException {
        try (var input = new ClassPathResource("embedding/tokenizer.json").getInputStream()) {
            tokenizer = HuggingFaceTokenizer.newInstance(input, Map.of(
                    "addSpecialTokens", "false",
                    "truncation", "DO_NOT_TRUNCATE",
                    "padding", "DO_NOT_PAD"
            ));
        }
    }

    public int countTokens(String text) {
        return tokenizer.encode(text, false, false).getIds().length;
    }

    public List<String> split(String content) {
        String text = content.replace("\r\n", "\n").replace('\r', '\n');
        List<String> fragments = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = findEnd(text, start);
            fragments.add(text.substring(start, end));
            start = end;
        }
        return fragments;
    }

    private int findEnd(String text, int start) {
        int lower = start + Character.charCount(text.codePointAt(start));
        int upper = endOnCharacter(text, Math.min(start + CHUNK_TOKENS * 2, text.length()));
        while (countTokens(text.substring(start, upper)) <= CHUNK_TOKENS) {
            lower = upper;
            if (upper == text.length()) {
                return upper;
            }
            upper = endOnCharacter(text, upper + Math.min(upper - start, text.length() - upper));
        }
        while (upper - lower > 1) {
            int middle = endOnCharacter(text, lower + (upper - lower) / 2);
            if (middle == lower) {
                break;
            }
            if (countTokens(text.substring(start, middle)) <= CHUNK_TOKENS) {
                lower = middle;
            } else {
                upper = middle;
            }
        }
        return lower;
    }

    private int endOnCharacter(String text, int end) {
        return end < text.length() && Character.isLowSurrogate(text.charAt(end)) ? end - 1 : end;
    }

    @PreDestroy
    public void close() {
        tokenizer.close();
    }
}
