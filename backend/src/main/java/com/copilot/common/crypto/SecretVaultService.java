package com.copilot.common.crypto;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

/**
 * AES-256-GCM credential vault using per-record random 12-byte IVs and
 * Additional Authenticated Data (AAD) binding ciphertext to (workspaceId, integrationId).
 */
@Service
@EnableConfigurationProperties(VaultProperties.class)
public class SecretVaultService {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    public record EncryptedSecret(
            byte[] ciphertext,
            byte[] iv,
            int keyVersion
    ) {}

    private final Map<Integer, SecretKey> keysByVersion;
    private final int activeKeyVersion;

    public SecretVaultService(VaultProperties properties) {
        byte[] keyBytes = decodeKey(properties.masterKeyV1());
        if (keyBytes.length != 32) {
            throw new IllegalStateException("copilot.vault.master-key-v1 must decode to exactly 32 bytes (AES-256)");
        }
        this.keysByVersion = Map.of(1, new SecretKeySpec(keyBytes, "AES"));
        this.activeKeyVersion = properties.activeKeyVersion();
        if (!keysByVersion.containsKey(activeKeyVersion)) {
            throw new IllegalStateException("Active vault key version not configured: " + activeKeyVersion);
        }
    }

    public EncryptedSecret encrypt(UUID workspaceId, UUID integrationId, String plaintext) {
        if (plaintext == null || plaintext.isEmpty()) {
            throw new SecretVaultException("Cannot encrypt empty secret");
        }
        byte[] iv = new byte[IV_LENGTH_BYTES];
        SECURE_RANDOM.nextBytes(iv);

        SecretKey key = keysByVersion.get(activeKeyVersion);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(buildAad(workspaceId, integrationId));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return new EncryptedSecret(ciphertext, iv, activeKeyVersion);
        } catch (GeneralSecurityException ex) {
            throw new SecretVaultException("Failed to encrypt secret", ex);
        }
    }

    public String decrypt(UUID workspaceId, UUID integrationId, byte[] ciphertext, byte[] iv, int keyVersion) {
        SecretKey key = keysByVersion.get(keyVersion);
        if (key == null) {
            throw new SecretVaultException("Unknown vault key version: " + keyVersion);
        }
        if (iv == null || iv.length != IV_LENGTH_BYTES) {
            throw new SecretVaultException("Invalid GCM IV length");
        }
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(buildAad(workspaceId, integrationId));
            byte[] plaintext = cipher.doFinal(ciphertext);
            return new String(plaintext, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException ex) {
            throw new SecretVaultException("Secret decryption or integrity verification failed", ex);
        }
    }

    private byte[] buildAad(UUID workspaceId, UUID integrationId) {
        return (workspaceId + ":" + integrationId).getBytes(StandardCharsets.UTF_8);
    }

    private byte[] decodeKey(String encoded) {
        try {
            return Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException ex) {
            return encoded.getBytes(StandardCharsets.UTF_8);
        }
    }
}
