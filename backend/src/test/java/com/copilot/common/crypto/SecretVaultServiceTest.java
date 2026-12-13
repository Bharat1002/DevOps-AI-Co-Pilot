package com.copilot.common.crypto;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecretVaultServiceTest {

    private static final String TEST_KEY_V1 = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes());

    private final SecretVaultService vault = new SecretVaultService(new VaultProperties(TEST_KEY_V1, 1));

    @Test
    void encryptAndDecryptRoundTripUsesUniqueRandomIv() {
        UUID workspaceId = UUID.randomUUID();
        UUID integrationId = UUID.randomUUID();
        String secret = "ghp_superSecretTokenValue1234567890";

        var first = vault.encrypt(workspaceId, integrationId, secret);
        var second = vault.encrypt(workspaceId, integrationId, secret);

        assertThat(first.iv()).hasSize(12);
        assertThat(first.keyVersion()).isEqualTo(1);
        assertThat(Arrays.equals(first.iv(), second.iv())).isFalse();
        assertThat(Arrays.equals(first.ciphertext(), second.ciphertext())).isFalse();

        assertThat(vault.decrypt(workspaceId, integrationId, first.ciphertext(), first.iv(), first.keyVersion()))
                .isEqualTo(secret);
        assertThat(vault.decrypt(workspaceId, integrationId, second.ciphertext(), second.iv(), second.keyVersion()))
                .isEqualTo(secret);
    }

    @Test
    void detectsCiphertextTampering() {
        UUID workspaceId = UUID.randomUUID();
        UUID integrationId = UUID.randomUUID();
        var encrypted = vault.encrypt(workspaceId, integrationId, "jenkins-api-token-xyz");

        byte[] tampered = Arrays.copyOf(encrypted.ciphertext(), encrypted.ciphertext().length);
        tampered[0] ^= 0x01;

        assertThatThrownBy(() -> vault.decrypt(workspaceId, integrationId, tampered, encrypted.iv(), 1))
                .isInstanceOf(SecretVaultException.class);
    }

    @Test
    void detectsCrossWorkspaceAadTampering() {
        UUID workspaceA = UUID.randomUUID();
        UUID workspaceB = UUID.randomUUID();
        UUID integrationId = UUID.randomUUID();
        var encrypted = vault.encrypt(workspaceA, integrationId, "ghp_workspaceASecret");

        assertThatThrownBy(() -> vault.decrypt(workspaceB, integrationId, encrypted.ciphertext(), encrypted.iv(), 1))
                .isInstanceOf(SecretVaultException.class);
    }
}
