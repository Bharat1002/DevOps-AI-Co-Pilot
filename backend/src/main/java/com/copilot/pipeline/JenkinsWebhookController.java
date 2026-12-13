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
public class JenkinsWebhookController {

    private final JenkinsWebhookService jenkinsWebhookService;

    public JenkinsWebhookController(JenkinsWebhookService jenkinsWebhookService) {
        this.jenkinsWebhookService = jenkinsWebhookService;
    }

    @PostMapping("/jenkins")
    @Operation(summary = "Receive HMAC-signed Jenkins stage and completion callbacks")
    public JenkinsWebhookService.JenkinsCallbackReceipt handleJenkinsCallback(
            @RequestHeader(value = "X-Copilot-Delivery", required = false) @Nullable String deliveryId,
            @RequestHeader(value = "X-Copilot-Timestamp", required = false) @Nullable String timestamp,
            @RequestHeader(value = "X-Copilot-Signature", required = false) @Nullable String signature,
            @RequestBody byte[] rawBody
    ) {
        return jenkinsWebhookService.processCallback(deliveryId, timestamp, signature, rawBody);
    }
}
