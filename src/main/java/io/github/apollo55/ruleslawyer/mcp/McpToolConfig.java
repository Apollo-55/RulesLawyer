package io.github.apollo55.ruleslawyer.mcp;

import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class McpToolConfig {

    @Bean
    public ToolCallbackProvider rulebookToolCallbackProvider(RulebookMcpTools rulebookMcpTools) {
        return MethodToolCallbackProvider.builder()
                .toolObjects(rulebookMcpTools)
                .build();
    }
}
