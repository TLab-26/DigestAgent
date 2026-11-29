package com.digest.agent.runner;

import com.digest.agent.service.ChatService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

import java.util.Scanner;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.mock;

class ConsoleChatRunnerTests {
    @ParameterizedTest
    @ValueSource(strings = {"", "0\n", "2\n", "1\n"})
    void closesOnlyTheConsoleWhenInputEnds(String input) {
        var runner = new ConsoleChatRunner(mock(ChatService.class), new MockEnvironment());
        try (var scanner = new Scanner(input)) {
            assertDoesNotThrow(() -> runner.runConsole(scanner));
        }
    }
}
