package com.sabya.taskorch.server;

import com.sabya.taskorch.history.HistoryService;
import com.sabya.taskorch.matching.MatchingService;
import com.sabya.taskorch.persistence.ExecutionStore;
import com.sabya.taskorch.persistence.HistoryStore;
import com.sabya.taskorch.persistence.TaskQueueStore;
import com.sabya.taskorch.persistence.memory.InMemoryExecutionStore;
import com.sabya.taskorch.persistence.memory.InMemoryHistoryStore;
import com.sabya.taskorch.persistence.memory.InMemoryTaskQueueStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OrchestratorConfig {

    @Bean
    public ExecutionStore executionStore() {
        return new InMemoryExecutionStore();
    }

    @Bean
    public HistoryStore historyStore() {
        return new InMemoryHistoryStore();
    }

    @Bean
    public TaskQueueStore taskQueueStore() {
        return new InMemoryTaskQueueStore();
    }

    @Bean
    public HistoryService historyService(ExecutionStore executionStore, HistoryStore historyStore,
                                         TaskQueueStore taskQueueStore) {
        return new HistoryService(executionStore, historyStore, taskQueueStore, 1);
    }

    @Bean
    public MatchingService matchingService(TaskQueueStore taskQueueStore) {
        return new MatchingService(taskQueueStore);
    }
}
