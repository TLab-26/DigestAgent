package com.digest.agent.mcp;

import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.repository.McpServerRepository;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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
            verify(repository).insertIfAbsent(eq(42L), eq("Issues"), eq(url), isNull(), schema.capture());
            var tool = json.readTree(schema.getValue()).path("tools").path(0);
            assertThat(tool.path("name").asString()).isEqualTo("list_updates");
            assertThat(tool.path("inputSchema").path("type").asString()).isEqualTo("object");
        }
    }

    @Test
    void savesNormalizedBearerTokenWhenRegisteringProtectedServer() throws Exception {
        try (var mockServer = new MockMcpServer(0, "mcp_secret_1")) {
            String url = mockServer.endpoint().toString();
            var saved = McpServer.builder().id(8L).name("Protected").url(url).apiKey("mcp_secret_1").build();
            when(repository.findByUserIdAndUrl(42L, url)).thenReturn(Optional.empty()).thenReturn(Optional.of(saved));
            var service = new McpRegistrationService(new McpSourceClient(), repository, json);

            assertThat(service.register(42L, "Protected", url, "Bearer mcp_secret_1")).isSameAs(saved);

            var schema = ArgumentCaptor.forClass(String.class);
            verify(repository).insertIfAbsent(eq(42L), eq("Protected"), eq(url), eq("mcp_secret_1"), schema.capture());
            var tool = json.readTree(schema.getValue()).path("tools").path(0);
            assertThat(tool.path("name").asString()).isEqualTo("list_updates");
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
    void returnsExistingRegistrationWhenSameOrBlankTokenPassed() {
        String url = "http://localhost:8091/mcp";
        var existing = McpServer.builder().id(7L).name("Issues").url(url).apiKey("tok1").build();
        when(repository.findByUserIdAndUrl(42L, url)).thenReturn(Optional.of(existing));
        var client = mock(McpSourceClient.class);
        var service = new McpRegistrationService(client, repository, json);

        assertThat(service.register(42L, "Issues", url, null)).isSameAs(existing);
        assertThat(service.register(42L, "Issues", url, "   ")).isSameAs(existing);
        assertThat(service.register(42L, "Issues", url, "Bearer tok1")).isSameAs(existing);
        verifyNoInteractions(client);
    }

    @Test
    void updatesTokenAndRediscoversToolsWhenNewTokenProvided() {
        var endpoint = URI.create("http://localhost:8091/mcp");
        String url = endpoint.toString();
        var existing = McpServer.builder().id(7L).name("Issues").url(url).apiKey("old").build();
        var updated = McpServer.builder().id(7L).name("Issues").url(url).apiKey("new-tok").build();
        when(repository.findByUserIdAndUrl(42L, url)).thenReturn(Optional.of(existing)).thenReturn(Optional.of(updated));
        var client = mock(McpSourceClient.class);
        var tool = Tool.builder().name("list_updates").description("Updates").build();
        when(client.listTools(endpoint, "new-tok")).thenReturn(List.of(tool));
        var service = new McpRegistrationService(client, repository, json);

        assertThat(service.register(42L, "Issues", url, "Bearer new-tok")).isSameAs(updated);

        var schema = ArgumentCaptor.forClass(String.class);
        verify(repository).updateAuthAndSchema(eq(7L), eq(42L), eq("new-tok"), schema.capture());
        assertThat(json.readTree(schema.getValue()).path("tools").path(0).path("name").asString())
                .isEqualTo("list_updates");
    }

    @Test
    void keepsExistingTokenWhenNewTokenDiscoveryFails() {
        var endpoint = URI.create("http://localhost:8091/mcp");
        String url = endpoint.toString();
        var existing = McpServer.builder().id(7L).name("Issues").url(url).apiKey("old").build();
        when(repository.findByUserIdAndUrl(42L, url)).thenReturn(Optional.of(existing));
        var client = mock(McpSourceClient.class);
        when(client.listTools(endpoint, "bad-tok")).thenThrow(new IllegalStateException("401 Unauthorized"));
        var service = new McpRegistrationService(client, repository, json);

        assertThatThrownBy(() -> service.register(42L, "Issues", url, "bad-tok"))
                .hasMessage("401 Unauthorized");
        verify(repository, never()).updateAuthAndSchema(eq(7L), eq(42L), eq("bad-tok"), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void leavesTheDatabaseUntouchedWhenDiscoveryFails() {
        var endpoint = URI.create("http://localhost:8091/mcp");
        var client = mock(McpSourceClient.class);
        when(client.listTools(endpoint, null)).thenThrow(new IllegalStateException("Discovery failed"));
        var service = new McpRegistrationService(client, repository, json);

        assertThatThrownBy(() -> service.register(42L, "Issues", endpoint.toString()))
                .hasMessage("Discovery failed");
        verify(repository).findByUserIdAndUrl(42L, endpoint.toString());
        verifyNoMoreInteractions(repository);
    }

    @Test
    void excludesApiKeyFromEntityToString() {
        var server = McpServer.builder()
                .id(1L)
                .name("Protected")
                .url("https://example.com/mcp")
                .apiKey("super-secret")
                .build();
        assertThat(server.toString()).doesNotContain("super-secret");
    }
}
