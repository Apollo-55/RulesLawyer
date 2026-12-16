package io.github.apollo55.ruleslawyer.rulebook.web;

import io.github.apollo55.ruleslawyer.rulebook.dto.RulePageResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleSearchResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookSummary;
import io.github.apollo55.ruleslawyer.rulebook.service.RulebookService;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;

@RestController
@RequestMapping("/api/rulebooks")
@Validated
public class RulebookController {

    private final RulebookService rulebookService;

    public RulebookController(RulebookService rulebookService) {
        this.rulebookService = rulebookService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public RulebookSummary uploadRulebook(
            @RequestParam("file") MultipartFile file,
            @RequestParam("title") @NotBlank String title,
            @RequestParam("gameSystem") @NotBlank String gameSystem
    ) {
        try {
            return rulebookService.importRulebook(title, gameSystem, file.getBytes());
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read uploaded PDF file", e);
        }
    }

    @GetMapping
    public List<RulebookSummary> listRulebooks(
            @RequestParam(value = "gameSystem", required = false) String gameSystem
    ) {
        return rulebookService.listRulebooks(gameSystem);
    }

    @GetMapping("/search")
    public RuleSearchResponse searchRules(
            @RequestParam(value = "rulebookId", required = false) Long rulebookId,
            @RequestParam("query") @NotBlank String query,
            @RequestParam(value = "page", required = false) Integer page,
            @RequestParam(value = "maxResults", required = false) Integer maxResults
    ) {
        return rulebookService.searchRules(rulebookId, query, page, maxResults);
    }

    @GetMapping("/{rulebookId}/pages/{pageNumber}")
    public RulePageResponse getPage(
            @PathVariable Long rulebookId,
            @PathVariable int pageNumber
    ) {
        return rulebookService.getPage(rulebookId, pageNumber);
    }

    @DeleteMapping("/{rulebookId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteRulebook(@PathVariable Long rulebookId) {
        rulebookService.deleteRulebook(rulebookId);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ProblemDetail handleIllegalArgument(IllegalArgumentException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }
}
