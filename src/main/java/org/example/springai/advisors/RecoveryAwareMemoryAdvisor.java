package org.example.springai.advisors;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.memory.ChatMemory;

public class RecoveryAwareMemoryAdvisor implements CallAdvisor {

    private final MessageChatMemoryAdvisor delegate;

    public RecoveryAwareMemoryAdvisor(ChatMemory chatMemory) {
        this.delegate = MessageChatMemoryAdvisor.builder(chatMemory)
                .order(-100)
                .build();
    }

    @Override
    public String getName() {
        return "Recovery-aware conversation memory";
    }

    @Override
    public int getOrder() {
        // Wrap the tool-loop advisor, whose order is 0.
        return -100;
    }

    @Override
    public ChatClientResponse adviseCall(
            ChatClientRequest request,
            CallAdvisorChain chain) {

        boolean resuming = request.context().containsKey(
                BoundedToolCallAdvisor.RESUME_CHECKPOINT
        );

        // A checkpoint already includes the conversation history.
        // The original request also recorded its user message in memory.
        ChatClientRequest prepared = resuming
                ? request
                : delegate.before(request, chain);

        ChatClientResponse response = chain.nextCall(prepared);

        // Record the final answer for both normal and resumed runs.
        return delegate.after(response, chain);
    }
}