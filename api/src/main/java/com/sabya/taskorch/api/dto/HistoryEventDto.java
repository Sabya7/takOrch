package com.sabya.taskorch.api.dto;


public record HistoryEventDto(
    long eventId,
    String eventType,
    byte[] payload
) {}
