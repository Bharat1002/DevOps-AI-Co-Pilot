import groovy.json.JsonOutput

/**
 * Sends an HMAC-SHA256 signed stage/execution callback to the Spring Boot control plane.
 * Headers: X-Copilot-Signature, X-Copilot-Delivery, X-Copilot-Timestamp.
 */
def call(Map args = [:]) {
    def callbackUrl = env.COPILOT_CALLBACK_URL ?: 'http://backend:8080/api/v1/webhooks/jenkins'
    def webhookSecret = env.JENKINS_WEBHOOK_SECRET ?: 'dev-jenkins-webhook-secret-change-me'
    def executionId = params.EXECUTION_ID ?: ''
    if (!executionId) {
        echo "[copilotNotify] EXECUTION_ID not set; skipping control plane callback for stage=${args.stageName}"
        return
    }

    def deliveryId = UUID.randomUUID().toString()
    def timestamp = (System.currentTimeMillis() / 1000L).toString()

    def payload = [
        executionId    : executionId,
        buildNumber    : (env.BUILD_NUMBER ?: '0').toInteger(),
        buildUrl       : env.BUILD_URL ?: '',
        stageName      : args.stageName ?: 'Unknown',
        stageOrder     : (args.stageOrder ?: 0).toInteger(),
        stageStatus    : args.stageStatus ?: 'RUNNING',
        executionStatus: args.executionStatus ?: 'RUNNING',
        durationMs     : args.durationMs ?: null,
        errorSummary   : args.errorSummary ?: null,
        imageRepository: args.imageRepository ?: null,
        imageTag       : args.imageTag ?: null,
        imageDigest    : args.imageDigest ?: null
    ]

    def jsonBody = JsonOutput.toJson(payload)
    def tmpFile = "copilot-notify-${deliveryId}.json"
    writeFile file: tmpFile, text: jsonBody

    try {
        sh """
            set -e
            SIG=\$(openssl dgst -sha256 -hmac '${webhookSecret}' -hex '${tmpFile}' | awk '{print \$NF}')
            curl -fsS -m 5 -X POST '${callbackUrl}' \
              -H 'Content-Type: application/json' \
              -H 'X-Copilot-Delivery: ${deliveryId}' \
              -H 'X-Copilot-Timestamp: ${timestamp}' \
              -H "X-Copilot-Signature: sha256=\${SIG}" \
              -H 'X-Correlation-Id: ${params.CORRELATION_ID ?: deliveryId}' \
              --data-binary '@${tmpFile}' || echo "[copilotNotify] Warning: callback failed; reconciler will recover."
        """
    } finally {
        sh "rm -f '${tmpFile}'"
    }
}
