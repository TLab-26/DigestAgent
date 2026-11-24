package com.digest.agent.embedding;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmbeddingTextTests {

    @Test
    void splitsRussianAndEmojiWithoutLosingText() throws Exception {
        var text = new EmbeddingText();
        try {
            String content = ("Моковая сводка 🚀, тестируем индексацию и переносы строк.\r\n").repeat(120);
            var fragments = text.split(content);
            assertTrue(fragments.size() > 1);
            assertEquals(content.replace("\r\n", "\n"), String.join("", fragments));
            for (String fragment : fragments) {
                assertTrue(text.countTokens(fragment) <= 384);
                assertTrue(!Character.isLowSurrogate(fragment.charAt(0)));
                assertTrue(!Character.isHighSurrogate(fragment.charAt(fragment.length() - 1)));
            }
        } finally {
            text.close();
        }
    }

    @Test
    void leavesShortMockDigestAsOneFragment() throws Exception {
        var text = new EmbeddingText();
        try {
            String content = "Релиз Aurora перенесли на 25 ноября.";
            assertEquals(java.util.List.of(content), text.split(content));
        } finally {
            text.close();
        }
    }
}
