package io.github.apollo55.ruleslawyer;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point for the RulesLawyer Spring Boot application.
 *
 * <p>Boots the HTTP REST API and Spring AI MCP server for ingesting, indexing,
 * and querying tabletop RPG rulebooks.
 */
@SpringBootApplication
public class RulesLawyerApplication {

    /**
     * Launches the RulesLawyer application.
     *
     * @param args command-line arguments forwarded to {@link SpringApplication#run(Class, String...)}
     */
    public static void main(String[] args) {
        SpringApplication.run(RulesLawyerApplication.class, args);
    }

}
