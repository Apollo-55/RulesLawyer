package io.github.apollo55.ruleslawyer.mcp;

import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spring configuration for registering RulesLawyer MCP tool beans.
 */
@Configuration
public class McpToolConfig {

    /**
     * Exposes {@link RulebookMcpTools} methods as Spring AI {@link ToolCallbackProvider}
     * callbacks for MCP clients.
     *
     * @param rulebookMcpTools component defining the {@code @Tool}-annotated rulebook operations
     * @return callback provider registering all rulebook MCP tools
     */
    @Bean
    public ToolCallbackProvider rulebookToolCallbackProvider(RulebookMcpTools rulebookMcpTools) {
        return MethodToolCallbackProvider.builder()
                .toolObjects(rulebookMcpTools)
                .build();
    }
}
