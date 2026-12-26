package org.example.springai.advisors;

import org.example.springai.checkpoint.CheckpointMessageSerializer;
import org.example.springai.checkpoint.InvestigationCheckpoint;
import org.example.springai.checkpoint.InvestigationCheckpointRepository;
import org.example.springai.checkpoint.InvestigationStatus;
import org.example.springai.exception.AgentCallLimitException;
import org.example.springai.exception.CheckpointPauseException;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.ToolCallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.tool.execution.ToolExecutionExceptionProcessor;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Limits model calls for one investigation and saves checkpoints.

 * Before each model call, saves the messages available at that boundary.
 * After a final model answer, saves the answer and marks the investigation
 * completed. Reaching the call limit marks it stopped.

 * Restores saved messages and the model-call count when an
 * unfinished checkpoint is supplied at startup.
 */
public class BoundedToolCallAdvisor extends ToolCallAdvisor {

    private static final String RUN_STATE =
            BoundedToolCallAdvisor.class.getName() + ".runState";
    public static final String RESUME_CHECKPOINT =
            BoundedToolCallAdvisor.class.getName() + ".resumeCheckpoint";
    private static final boolean SIMULATE_PAUSE_AFTER_FIRST_TOOL_BATCH = false;

    private final int maxModelCalls;
    private final InvestigationCheckpointRepository repository;
    private final CheckpointMessageSerializer serializer;

    public BoundedToolCallAdvisor(
            int maxModelCalls,
            ToolExecutionExceptionProcessor exceptionProcessor,
            InvestigationCheckpointRepository repository,
            CheckpointMessageSerializer serializer) {

        super(
                ToolCallingManager.builder()
                        .toolExecutionExceptionProcessor(exceptionProcessor)
                        .build(),
                0
        );

        if (maxModelCalls < 1) {
            throw new IllegalArgumentException(
                    "maxModelCalls must be at least 1"
            );
        }

        this.maxModelCalls = maxModelCalls;
        this.repository = repository;
        this.serializer = serializer;
    }

    @Override
    protected ChatClientRequest doInitializeLoop(
            ChatClientRequest request,
            CallAdvisorChain chain) {

        String conversationId =
                (String) request.context().get(ChatMemory.CONVERSATION_ID);

        if (conversationId == null || conversationId.isBlank()) {
            throw new IllegalArgumentException(
                    "A conversation ID is required for checkpointing"
            );
        }

        InvestigationCheckpoint checkpoint =
                (InvestigationCheckpoint) request.context()
                        .get(RESUME_CHECKPOINT);

        if (checkpoint != null) {
            if (!conversationId.equals(checkpoint.conversationId())) {
                throw new IllegalArgumentException(
                        "Checkpoint belongs to a different conversation"
                );
            }

            if (checkpoint.status() != InvestigationStatus.IN_PROGRESS) {
                throw new IllegalArgumentException(
                        "Only an unfinished investigation can be resumed"
                );
            }

            if (checkpoint.modelCallsUsed() < 0
                    || checkpoint.modelCallsUsed() > maxModelCalls) {
                throw new IllegalArgumentException(
                        "Checkpoint has an invalid model-call count"
                );
            }

            List<Message> restored =
                    serializer.deserialize(checkpoint.messagesJson());

            if (restored.isEmpty()) {
                throw new IllegalArgumentException(
                        "Checkpoint contains no messages"
                );
            }

            RunState state = new RunState(
                    checkpoint.investigationId(),
                    conversationId
            );

            state.modelCallsUsed.set(checkpoint.modelCallsUsed());

            System.out.println(
                    "Resuming investigation "
                            + checkpoint.investigationId()
                            + " after "
                            + checkpoint.modelCallsUsed()
                            + " saved model calls."
            );

            // Replace all request messages with the saved execution state.
            // This also avoids duplicating the default system prompt.
            return request.mutate()
                    .prompt(request.prompt().mutate()
                            .messages(restored)
                            .build())
                    .context(RUN_STATE, state)
                    .build();
        }

        RunState state = new RunState(
                UUID.randomUUID().toString(),
                conversationId
        );

        return request.mutate()
                .context(RUN_STATE, state)
                .build();
    }

    @Override
    protected ChatClientRequest doBeforeCall(
            ChatClientRequest request,
            CallAdvisorChain chain) {

        RunState state = (RunState) request.context().get(RUN_STATE);

        // Includes the previous completed tool batch, if there was one.
        state.messages = List.copyOf(
                request.prompt().getInstructions()
        );

        if (state.modelCallsUsed.get() >= maxModelCalls) {
            save(state, InvestigationStatus.STOPPED);

            throw new AgentCallLimitException(
                    "Agent stopped after " + maxModelCalls
                            + " model calls without a final answer."
            );
        }

        // Save before starting the next model call.
        save(state, InvestigationStatus.IN_PROGRESS);

        boolean resuming =
                request.context().containsKey(RESUME_CHECKPOINT);

        if (SIMULATE_PAUSE_AFTER_FIRST_TOOL_BATCH
                && !resuming
                && state.modelCallsUsed.get() == 1) {

            throw new CheckpointPauseException(
                    "Test pause: checkpoint saved after the first tool batch."
            );
        }

        int step = state.modelCallsUsed.incrementAndGet();
        System.out.println("Agent step: " + step);

        return request;
    }

    @Override
    protected ChatClientResponse doAfterCall(
            ChatClientResponse response,
            CallAdvisorChain chain) {

        var modelResponse = response.chatResponse();

        if (modelResponse == null || modelResponse.getResult() == null) {
            throw new IllegalStateException(
                    "Model returned no usable response"
            );
        }

        // A tool request is not a final answer.
        // Spring AI executes those tools after this hook returns.
        if (modelResponse.hasToolCalls()) {
            return response;
        }

        RunState state = (RunState) response.context().get(RUN_STATE);

        // Include the final assistant answer in the completed checkpoint.
        List<Message> completedMessages =
                new ArrayList<>(state.messages);

        completedMessages.add(
                modelResponse.getResult().getOutput()
        );

        state.messages = List.copyOf(completedMessages);

        save(state, InvestigationStatus.COMPLETED);

        return response;
    }

    private void save(
            RunState state,
            InvestigationStatus status) {

        repository.save(new InvestigationCheckpoint(
                state.investigationId,
                state.conversationId,
                status,
                state.modelCallsUsed.get(),
                serializer.serialize(state.messages)
        ));

        System.out.println(
                "Checkpoint saved: investigation="
                        + state.investigationId
                        + ", status=" + status
                        + ", model calls used="
                        + state.modelCallsUsed.get()
                        + ", messages=" + state.messages.size()
        );
    }

    /**
     * Per-investigation state, carried through the advisor context.
     * It is not shared between separate user questions.
     */
    private static final class RunState {

        private final String investigationId;
        private final String conversationId;
        private final AtomicInteger modelCallsUsed = new AtomicInteger();
        private List<Message> messages = List.of();

        private RunState(
                String investigationId,
                String conversationId) {

            this.investigationId = investigationId;
            this.conversationId = conversationId;
        }
    }
}