package com.copilot.common.crypto;

public class SecretVaultException extends RuntimeException {

    public SecretVaultException(String message, Throwable cause) {
        super(message, cause);
    }

    public SecretVaultException(String message) {
        super(message);
    }
}
