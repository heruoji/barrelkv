package io.github.heruoji.barrelkv.exception;

public class BarrelKvException extends RuntimeException {

    public BarrelKvException(String message) {
        super(message);
    }

    public BarrelKvException(String message, Throwable cause) {
        super(message, cause);
    }
}
