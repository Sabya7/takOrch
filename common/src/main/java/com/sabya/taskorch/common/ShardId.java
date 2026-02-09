package com.sabya.taskorch.common;


public final class ShardId {

    private final int value;

    public ShardId(int value) {
        if (value < 0) {
            throw new IllegalArgumentException("shardId must be >= 0");
        }
        this.value = value;
    }

    public int getValue() {
        return value;
    }

    public static ShardId of(Namespace namespace, WorkflowId workflowId, int numShards) {
        int hash = (namespace.getValue() + ":" + workflowId.getValue()).hashCode();
        int shard = Math.floorMod(hash, numShards);
        return new ShardId(shard);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        ShardId shardId = (ShardId) o;
        return value == shardId.value;
    }

    @Override
    public int hashCode() {
        return Integer.hashCode(value);
    }
}
