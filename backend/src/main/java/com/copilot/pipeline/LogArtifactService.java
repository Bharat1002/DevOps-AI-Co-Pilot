package com.copilot.pipeline;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Persists pipeline console logs as gzipped files on the artifact volume (ADR-008)
 * to keep multi-megabyte logs out of PostgreSQL WAL/tables.
 */
@Service
public class LogArtifactService {

    public record StoredLogArtifact(
            String relativePath,
            long uncompressedByteSize
    ) {}

    private final Path artifactsRoot;

    public LogArtifactService(@Value("${copilot.artifacts-dir:./artifacts}") String artifactsDir) {
        this.artifactsRoot = Path.of(artifactsDir).toAbsolutePath().normalize();
    }

    public StoredLogArtifact writeExecutionLog(UUID executionId, String logContent) {
        byte[] utf8 = logContent.getBytes(StandardCharsets.UTF_8);
        String relativePath = "executions/" + executionId + ".log.gz";
        Path target = resolveSafe(relativePath);
        try {
            Files.createDirectories(target.getParent());
            try (OutputStream fileOut = Files.newOutputStream(target);
                 GZIPOutputStream gzipOut = new GZIPOutputStream(fileOut)) {
                gzipOut.write(utf8);
            }
            return new StoredLogArtifact(relativePath, utf8.length);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to write gzipped log artifact for execution " + executionId, ex);
        }
    }

    public String readExecutionLog(String relativePath) {
        Path source = resolveSafe(relativePath);
        if (!Files.exists(source)) {
            return "";
        }
        try (InputStream fileIn = Files.newInputStream(source);
             GZIPInputStream gzipIn = new GZIPInputStream(fileIn);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            gzipIn.transferTo(out);
            return out.toString(StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read gzipped log artifact: " + relativePath, ex);
        }
    }

    private Path resolveSafe(String relativePath) {
        Path resolved = artifactsRoot.resolve(relativePath).normalize();
        if (!resolved.startsWith(artifactsRoot)) {
            throw new IllegalArgumentException("Invalid artifact path traversal attempt: " + relativePath);
        }
        return resolved;
    }
}
