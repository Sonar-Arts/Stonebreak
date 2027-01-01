package com.stonebreak.frozen;

import java.io.IOException;
import java.nio.file.Path;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenUnreadableSaveFileException extends IOException {

    public FrozenUnreadableSaveFileException(Path file, Throwable cause) {
        super(file.getFileName() + " is unreadable: " + cause.getMessage(), cause);
    }
}
