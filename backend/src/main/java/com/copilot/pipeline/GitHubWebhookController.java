package com.copilot.pipeline;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/webhooks")
@Tag(name = "Webhooks", description = "HMAC-SHA256 verified inbound webhooks from GitHub and Jenkins")
public class GitHubWebhookController {

    private final GitHubWebhookService webhookService;

    public GitHubWebhookController(GitHubWebhookService webhookService) {
        this.webhookService = webhookService;
    }

    @PostMapping("/github")
    @Operation(summary = "Receive signed, idempotent GitHub push/PR webhooks")
    public GitHubWebhookService.WebhookReceiptResponse handleGitHubWebhook(
            @RequestHeader(value = "X-GitHub-Delivery", required = false) @Nullable String deliveryId,
            @RequestHeader(value = "X-GitHub-Event", required = false) @Nullable String eventType,
            @RequestHeader(value = "X-Hub-Signature-256", required = false) @Nullable String signature,
            @RequestBody byte[] rawBody
    ) {
        return webhookService.processWebhook(deliveryId, eventType, signature, rawBody);
    }
}
