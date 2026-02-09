package com.sabya.taskorch.api.dto;


public record CommandDto(
    String commandType,
    byte[] payload
) {
    public static final String SCHEDULE_ACTIVITY = "SCHEDULE_ACTIVITY";
    public static final String COMPLETE_WORKFLOW = "COMPLETE_WORKFLOW";
    public static final String FAIL_WORKFLOW = "FAIL_WORKFLOW";
    public static final String START_TIMER = "START_TIMER";
}
