package com.digest.agent.mcp;

import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.repository.McpServerRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class McpRegistrationServiceTests {
    private final McpServerRepository repository = mock(McpServerRepository.class);
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void savesDiscoveredToolSchemaForTheCurrentUser() throws Exception {
        try (var mockServer = new MockMcpServer(0)) {
            String url = mockServer.endpoint().toString();
            var saved = McpServer.builder().id(7L).name("Issues").url(url).build();
            when(repository.findByUserIdAndUrl(42L, url)).thenReturn(Optional.empty()).thenReturn(Optional.of(saved));
            var service = new McpRegistrationService(new McpSourceClient(), repository, json);

            assertThat(service.register(42L, "Issues", url)).isSameAs(saved);

            var schema = ArgumentCaptor.forClass(String.class);
            verify(repository).insertIfAbsent(eq(42L), eq("Issues"), eq(url), schema.capture());
            var tool = json.readTree(schema.getValue()).path("tools").path(0);
            assertThat(tool.path("name").asString()).isEqualTo("list_updates");
            assertThat(tool.path("inputSchema").path("type").asString()).isEqualTo("object");
        }
    }

    @Test
    void returnsAnExistingRegistrationWithoutContactingTheServer() {
        String url = "http://localhost:8091/mcp";
        var existing = McpServer.builder().id(7L).name("Issues").url(url).build();
        when(repository.findByUserIdAndUrl(42L, url)).thenReturn(Optional.of(existing));
        var client = mock(McpSourceClient.class);
        var service = new McpRegistrationService(client, repository, json);

        assertThat(service.register(42L, "Issues", url)).isSameAs(existing);
        verifyNoInteractions(client);
    }

    @Test
    void leavesTheDatabaseUntouchedWhenDiscoveryFails() {
        var endpoint = URI.create("http://localhost:8091/mcp");
        var client = mock(McpSourceClient.class);
        when(client.listTools(endpoint)).thenThrow(new IllegalStateException("Discovery failed"));
        var service = new McpRegistrationService(client, repository, json);

        assertThatThrownBy(() -> service.register(42L, "Issues", endpoint.toString()))
                .hasMessage("Discovery failed");
        verify(repository).findByUserIdAndUrl(42L, endpoint.toString());
        verifyNoMoreInteractions(repository);
    }
}
