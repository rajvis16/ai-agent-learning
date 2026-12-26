package org.example.springai.checkpoint;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class CheckpointMessageSerializer {

    private final ObjectMapper objectMapper = JsonMapper.builder().build();

    /**
     * Supports the text messages and tool exchanges used by our console.
     * Provider metadata and media attachments are not part of this format.
     */
    public String serialize(List<Message> messages) {
        List<SavedMessage> savedMessages = messages.stream()
                .map(this::toSavedMessage)
                .toList();

        try {
            return objectMapper.writeValueAsString(savedMessages);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(
                    "Could not serialize checkpoint messages",
                    e
            );
        }
    }

    public List<Message> deserialize(String json) {
        try {
            List<SavedMessage> savedMessages = objectMapper.readValue(
                    json,
                    new TypeReference<List<SavedMessage>>() {}
            );

            return savedMessages.stream()
                    .map(this::toMessage)
                    .toList();

        } catch (JsonProcessingException e) {
            throw new IllegalStateException(
                    "Could not deserialize checkpoint messages",
                    e
            );
        }
    }

    private SavedMessage toSavedMessage(Message message) {
        // Reject unsupported media rather than silently losing it.
        if (message instanceof UserMessage user
                && !user.getMedia().isEmpty()) {
            throw new IllegalArgumentException(
                    "Checkpoint serialization does not support user media"
            );
        }

        if (message instanceof AssistantMessage assistant) {
            if (!assistant.getMedia().isEmpty()) {
                throw new IllegalArgumentException(
                        "Checkpoint serialization does not support assistant media"
                );
            }

            return new SavedMessage(
                    message.getMessageType(),
                    message.getText(),
                    assistant.getToolCalls(),
                    List.of()
            );
        }

        if (message instanceof ToolResponseMessage toolResponse) {
            return new SavedMessage(
                    message.getMessageType(),
                    message.getText(),
                    List.of(),
                    toolResponse.getResponses()
            );
        }

        return new SavedMessage(
                message.getMessageType(),
                message.getText(),
                List.of(),
                List.of()
        );
    }

    private Message toMessage(SavedMessage saved) {
        return switch (saved.type()) {
            case SYSTEM -> new SystemMessage(saved.text());

            case USER -> new UserMessage(saved.text());

            case ASSISTANT -> AssistantMessage.builder()
                    .content(saved.text())
                    .toolCalls(saved.toolCalls())
                    .build();

            case TOOL -> ToolResponseMessage.builder()
                    .responses(saved.toolResponses())
                    .build();
        };
    }

    public record SavedMessage(
            MessageType type,
            String text,
            List<AssistantMessage.ToolCall> toolCalls,
            List<ToolResponseMessage.ToolResponse> toolResponses
    ) {
    }
}