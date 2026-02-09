package com.sabya.taskorch.common;

import java.util.Objects;


public final class WorkflowId {

    private final String value;

    public WorkflowId(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("workflowId must be non-blank");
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
        WorkflowId that = (WorkflowId) o;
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
