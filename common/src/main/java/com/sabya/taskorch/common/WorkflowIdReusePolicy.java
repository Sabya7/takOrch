package com.sabya.taskorch.common;


public enum WorkflowIdReusePolicy {
    
    REJECT_DUPLICATE,
    
    ALLOW_DUPLICATE,
    
    ALLOW_DUPLICATE_FAILED_ONLY
}
