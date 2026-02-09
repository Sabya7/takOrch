package com.sabya.taskorch.common;

import java.util.Objects;


public final class TaskQueue {

    private final String value;

    public TaskQueue(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("taskQueue must be non-blank");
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
        TaskQueue that = (TaskQueue) o;
        return value.equals(that.value);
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
