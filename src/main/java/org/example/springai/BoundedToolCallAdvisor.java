package org.example.springai;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.advisor.ToolCallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.tool.execution.ToolExecutionExceptionProcessor;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Limits the number of model calls allowed for one user question.

 * Spring AI manages the tool-calling loop: call the model, execute
 * requested tools, return their results, and repeat until an answer
 * is produced. This advisor adds a stopping rule to that loop.

 * A new counter is created for each question. Before every model call,
 * the advisor checks the counter and throws AgentCallLimitException
 * if the configured limit has already been reached.

 * The limit counts model calls, including the final-answer call.
 * One model response may request multiple tools, so this is not a
 * limit on individual tool executions.

 * This advisor does not impose timeouts or persist execution state.
 */
public class BoundedToolCallAdvisor extends ToolCallAdvisor {

    private static final String CALL_COUNTER = BoundedToolCallAdvisor.class.getName() + ".callCounter";

    private final int maxModelCalls;

    public BoundedToolCallAdvisor(int maxModelCalls,
                                  ToolExecutionExceptionProcessor exceptionProcessor) {
        super(ToolCallingManager.builder().toolExecutionExceptionProcessor(exceptionProcessor).build(), 0);

        if (maxModelCalls < 1) {
            throw new IllegalArgumentException(
                    "maxModelCalls must be at least 1"
            );
        }

        this.maxModelCalls = maxModelCalls;
    }

    @Override
    protected ChatClientRequest doInitializeLoop(ChatClientRequest request, CallAdvisorChain chain) {

        // Each user question receives its own counter.
        return request.mutate()
                .context(CALL_COUNTER, new AtomicInteger())
                .build();
    }

    @Override
    protected ChatClientRequest doBeforeCall(ChatClientRequest request, CallAdvisorChain chain) {

        AtomicInteger counter = (AtomicInteger) request.context().get(CALL_COUNTER);

        if (counter.get() >= maxModelCalls) {
            throw new AgentCallLimitException(
                    "Agent stopped after " + maxModelCalls
                            + " model calls without a final answer."
            );
        }

        int step = counter.incrementAndGet();
        System.out.println("Agent step: " + step);

        return request;
    }

    public static class AgentCallLimitException extends RuntimeException {

        public AgentCallLimitException(String message) {
            super(message);
        }
    }
}