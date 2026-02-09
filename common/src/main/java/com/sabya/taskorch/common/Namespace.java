package com.sabya.taskorch.common;

import java.util.Objects;


public final class Namespace {

    public static final Namespace DEFAULT = new Namespace("default");

    private final String value;

    public Namespace(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("namespace must be non-blank");
        }
        this.value = value;
    }

    public String getValue() {
        return value;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Namespace namespace = (Namespace) o;
        return value.equals(namespace.value);
    }

    @Override
    public int hashCode() {
        return value.hashCode();
    }

    @Override
    public String toString() {
        return value;
    }
}
