package com.aiops.assistant.controller;

import com.aiops.assistant.common.Result;
import com.aiops.assistant.dto.KnowledgeBaseDetailResponse;
import com.aiops.assistant.dto.KnowledgeBaseResponse;
import com.aiops.assistant.dto.KnowledgeContentResponse;
import com.aiops.assistant.dto.KnowledgeContentUpdateRequest;
import com.aiops.assistant.dto.KnowledgeCreateRequest;
import com.aiops.assistant.dto.KnowledgeUpdateRequest;
import com.aiops.assistant.dto.PageResult;
import com.aiops.assistant.service.AuthService;
import com.aiops.assistant.service.KnowledgeBaseService;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.validation.Valid;
import javax.validation.constraints.Max;
import javax.validation.constraints.Min;

/**
 * 知识库管理接口：全部要求登录；用户身份只从 JWT 认证上下文获取。
 */
@RestController
@RequestMapping("/api/kb")
@Validated
public class KnowledgeBaseController {

    private final KnowledgeBaseService knowledgeBaseService;
    private final AuthService authService;

    public KnowledgeBaseController(KnowledgeBaseService knowledgeBaseService, AuthService authService) {
        this.knowledgeBaseService = knowledgeBaseService;
        this.authService = authService;
    }

    @PostMapping
    public Result<KnowledgeBaseDetailResponse> create(@Valid @RequestBody KnowledgeCreateRequest request,
                                                      Authentication authentication) {
        return Result.ok(knowledgeBaseService.create(request, currentUserId(authentication)));
    }

    @GetMapping
    public Result<PageResult<KnowledgeBaseResponse>> list(
            @RequestParam(defaultValue = "1") @Min(value = 1, message = "page 必须大于等于 1") int page,
            @RequestParam(defaultValue = "10") @Min(value = 1, message = "size 必须大于等于 1")
            @Max(value = 100, message = "size 不能超过 100") int size,
            Authentication authentication) {
        return Result.ok(knowledgeBaseService.list(currentUserId(authentication), page, size));
    }

    @GetMapping("/{id}")
    public Result<KnowledgeBaseDetailResponse> detail(@PathVariable("id") Long id, Authentication authentication) {
        return Result.ok(knowledgeBaseService.detail(id, currentUserId(authentication)));
    }

    @PutMapping("/{id}")
    public Result<KnowledgeBaseDetailResponse> update(@PathVariable("id") Long id,
                                                      @Valid @RequestBody KnowledgeUpdateRequest request,
                                                      Authentication authentication) {
        return Result.ok(knowledgeBaseService.update(id, request, currentUserId(authentication)));
    }

    @GetMapping("/{id}/content")
    public Result<KnowledgeContentResponse> content(@PathVariable("id") Long id,
                                                    Authentication authentication) {
        return Result.ok(knowledgeBaseService.content(id, currentUserId(authentication)));
    }

    @PutMapping("/{id}/content")
    public Result<KnowledgeContentResponse> updateContent(
            @PathVariable("id") Long id,
            @Valid @RequestBody KnowledgeContentUpdateRequest request,
            Authentication authentication) {
        return Result.ok(knowledgeBaseService.updateContent(id, request, currentUserId(authentication)));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable("id") Long id, Authentication authentication) {
        knowledgeBaseService.delete(id, currentUserId(authentication));
        return Result.ok();
    }

    private Long currentUserId(Authentication authentication) {
        return authService.currentUser(authentication.getName()).getId();
    }
}
