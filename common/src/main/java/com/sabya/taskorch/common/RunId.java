package com.sabya.taskorch.common;

import java.util.Objects;
import java.util.UUID;


public final class RunId {

    private final UUID value;

    public RunId(UUID value) {
        this.value = Objects.requireNonNull(value);
    }

    public static RunId generate() {
        return new RunId(UUID.randomUUID());
    }

    public UUID getValue() {
        return value;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        RunId runId = (RunId) o;
        return value.equals(runId.value);
    }

    @Override
    public int hashCode() {
        return value.hashCode();
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
