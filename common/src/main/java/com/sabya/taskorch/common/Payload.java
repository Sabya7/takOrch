package com.sabya.taskorch.common;

import java.util.Objects;


public final class Payload {

    private final byte[] data;

    public Payload(byte[] data) {
        this.data = data == null ? new byte[0] : data.clone();
    }

    public static Payload fromUtf8(String json) {
        return new Payload(json == null ? new byte[0] : json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    public byte[] getData() {
        return data.clone();
    }

    public String toUtf8() {
        return new String(data, java.nio.charset.StandardCharsets.UTF_8);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Payload payload = (Payload) o;
        return java.util.Arrays.equals(data, payload.data);
    }

    @Override
    public int hashCode() {
        return java.util.Arrays.hashCode(data);
    }
}
