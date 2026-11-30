package com.aiops.assistant.controller;

import com.aiops.assistant.common.Result;
import com.aiops.assistant.dto.KnowledgeChunkResponse;
import com.aiops.assistant.dto.KnowledgeIndexStatusResponse;
import com.aiops.assistant.dto.KnowledgeSearchRequest;
import com.aiops.assistant.dto.KnowledgeSearchResponse;
import com.aiops.assistant.service.AuthService;
import com.aiops.assistant.service.KnowledgeIndexService;
import com.aiops.assistant.service.KnowledgeSearchService;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.validation.Valid;
import java.util.List;

@RestController
@RequestMapping("/api/kb")
@Validated
public class KnowledgeRagController {

    private final KnowledgeIndexService knowledgeIndexService;
    private final KnowledgeSearchService knowledgeSearchService;
    private final AuthService authService;

    public KnowledgeRagController(KnowledgeIndexService knowledgeIndexService,
                                  KnowledgeSearchService knowledgeSearchService,
                                  AuthService authService) {
        this.knowledgeIndexService = knowledgeIndexService;
        this.knowledgeSearchService = knowledgeSearchService;
        this.authService = authService;
    }

    @GetMapping("/{id}/chunks")
    public Result<List<KnowledgeChunkResponse>> chunks(@PathVariable("id") Long id,
                                                       Authentication authentication) {
        return Result.ok(knowledgeIndexService.chunks(id, currentUserId(authentication)));
    }

    @PostMapping("/{id}/index")
    public Result<KnowledgeIndexStatusResponse> index(@PathVariable("id") Long id,
                                                      Authentication authentication) {
        return Result.ok(knowledgeIndexService.reindex(id, currentUserId(authentication)));
    }

    @GetMapping("/{id}/index-status")
    public Result<KnowledgeIndexStatusResponse> indexStatus(@PathVariable("id") Long id,
                                                            Authentication authentication) {
        return Result.ok(knowledgeIndexService.status(id, currentUserId(authentication)));
    }

    @PostMapping("/search")
    public Result<KnowledgeSearchResponse> search(@Valid @RequestBody KnowledgeSearchRequest request,
                                                  Authentication authentication) {
        return Result.ok(knowledgeSearchService.search(request, currentUserId(authentication)));
    }

    private Long currentUserId(Authentication authentication) {
        return authService.currentUser(authentication.getName()).getId();
    }
}
