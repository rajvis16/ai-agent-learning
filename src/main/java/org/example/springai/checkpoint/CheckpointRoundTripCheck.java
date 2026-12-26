package org.example.springai.checkpoint;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@Profile("checkpoint-test")
@Order(-200)
public class CheckpointRoundTripCheck implements CommandLineRunner {

    private final InvestigationCheckpointRepository repository;
    private final CheckpointMessageSerializer serializer;

    public CheckpointRoundTripCheck(
            InvestigationCheckpointRepository repository,
            CheckpointMessageSerializer serializer) {

        this.repository = repository;
        this.serializer = serializer;
    }

    @Override
    public void run(String... args) {
        var toolCall = new AssistantMessage.ToolCall(
                "test-call-1",
                "function",
                "getOrders",
                "{\"customerId\":\"123\"}"
        );

        var toolResponse = new ToolResponseMessage.ToolResponse(
                "test-call-1",
                "getOrders",
                "[\"456\"]"
        );

        List<Message> messages = List.of(
                new UserMessage(
                        "Find the shipping details for customer 123."
                ),
                AssistantMessage.builder()
                        .content("")
                        .toolCalls(List.of(toolCall))
                        .build(),
                ToolResponseMessage.builder()
                        .responses(List.of(toolResponse))
                        .build()
        );

        var checkpoint = new InvestigationCheckpoint(
                "checkpoint-roundtrip-test",
                "checkpoint-test-conversation",
                InvestigationStatus.IN_PROGRESS,
                1,
                serializer.serialize(messages)
        );

        repository.save(checkpoint);

        InvestigationCheckpoint loaded = repository
                .findById(checkpoint.investigationId())
                .orElseThrow(() -> new IllegalStateException(
                        "Checkpoint was not found after saving"
                ));

        // Verifies every stored checkpoint field, including the JSON.
        require(checkpoint.equals(loaded),
                "Loaded checkpoint differs from saved checkpoint");

        List<Message> restored =
                serializer.deserialize(loaded.messagesJson());

        require(restored.size() == 3,
                "Unexpected restored message count");

        require(restored.get(0) instanceof UserMessage,
                "User message type was not preserved");

        require(messages.get(0).getText().equals(restored.get(0).getText()),
                "User question was not preserved");

        require(restored.get(1) instanceof AssistantMessage,
                "Assistant message type was not preserved");

        AssistantMessage assistant = (AssistantMessage) restored.get(1);

        require(assistant.getToolCalls().equals(List.of(toolCall)),
                "Tool-call ID, name, type or arguments changed");

        require(restored.get(2) instanceof ToolResponseMessage,
                "Tool response type was not preserved");

        ToolResponseMessage result =
                (ToolResponseMessage) restored.get(2);

        require(result.getResponses().equals(List.of(toolResponse)),
                "Tool response ID, name or data changed");

        System.out.println(
                "PASS: checkpoint saved, loaded and restored with tool details."
        );
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }
}