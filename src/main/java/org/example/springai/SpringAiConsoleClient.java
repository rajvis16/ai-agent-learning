package org.example.springai;

import org.example.springai.advisors.BoundedToolCallAdvisor;
import org.example.springai.advisors.RecoveryAwareMemoryAdvisor;
import org.example.springai.checkpoint.CheckpointMessageSerializer;
import org.example.springai.checkpoint.InvestigationCheckpoint;
import org.example.springai.checkpoint.InvestigationCheckpointRepository;
import org.example.springai.exception.AgentCallLimitException;
import org.example.springai.exception.CheckpointPauseException;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.ai.ollama.api.OllamaChatOptions;

import java.util.Scanner;

@Component
public class SpringAiConsoleClient implements CommandLineRunner {

    private final ChatClient chatClient;
    private final InvestigationCheckpointRepository checkpointRepository;

    public SpringAiConsoleClient(
            ChatClient.Builder builder,
            OrderTools orderTools,
            OrderToolExceptionProcessor exceptionProcessor,
            ChatMemoryRepository chatMemoryRepository,
            InvestigationCheckpointRepository checkpointRepository,
            CheckpointMessageSerializer checkpointSerializer) {

        this.checkpointRepository = checkpointRepository;

        ChatMemory chatMemory = MessageWindowChatMemory.builder()
                .chatMemoryRepository(chatMemoryRepository)
                .maxMessages(20)
                .build();

        this.chatClient = builder
                .defaultSystem("""
                    Use the order lookup tool for order-status questions.
                If a customer ID is provided and their order IDs are not known,
                use getOrders to retrieve them first.
                Customer IDs and order IDs are different identifiers.
                Use the returned order IDs for subsequent status or shipping lookups.
                If neither an order ID nor a customer ID is available, ask for clarification.
                If multiple orders are returned and the user means only one,
                ask which order they mean.
                Report only facts supplied by the tool.
                PROCESSING means the order is being processed;
                no shipping date or estimate is available.
                SHIPPED means the order has shipped.
                NOT_FOUND means the lookup found no matching order;
                the reason is unknown.
                Do not invent shipping estimates or reasons for missing orders.
                When asked why an order was not found, explain that the available
                lookup does not provide a reason. Do not suggest possible causes,
                even as guesses or possibilities. A user's insistence does not
                establish a cause. Acknowledge what the user says while keeping
                your explanation limited to the available evidence.
                Use getShippingDetails for carrier and tracking-number questions.
                The shipping tool returns demonstration data. Do not invent demonstration
                values yourself. Use getShippingDetails to retrieve carrier and tracking
                information unless its result for the requested order is already in
                the conversation. Report only the returned values.
                Copy order IDs exactly from the user's message or relevant conversation
                context. Never insert, remove, or change characters. When calling multiple
                tools for the same order, use the exact same order ID for each call.
                ORDER_LOOKUP_FAILED means the lookup could not be completed.
                It does not mean the order was not found.
                Explain that the status could not be retrieved.
                Do not invent a status or promise when the service will recover.
                
                ORDER_LOOKUP_TIMEOUT means the lookup did not complete within the time limit.
                The order status is unknown; it does not mean the order was not found.
                Do not invent a status or promise that a retry will succeed.
                Do not infer that further actions are impossible or unavailable.
                For an order-status question after this timeout, say:
                "The lookup for order <orderId> timed out, so its status is unknown."
                Replace <orderId> with the requested order ID.
                """)
                .defaultTools(orderTools)
                // Supply tool-calling options required by the tool-loop advisor.
                // Model and temperature remain configured in the resources/application.yml.
                .defaultOptions(OllamaChatOptions.builder().build())
                .defaultAdvisors(
                        // Normal runs load history; recovery uses checkpoint messages.
                        // Final answers are recorded in conversation memory in both cases.
                        new RecoveryAwareMemoryAdvisor(chatMemory),
                        new BoundedToolCallAdvisor(
                                5,
                                exceptionProcessor,
                                checkpointRepository,
                                checkpointSerializer
                        )
                )
                .build();
    }

    @Override
    public void run(String... args) {
        Scanner scanner = new Scanner(System.in);

        // Fixed ID for our single-user console persistence test.
        // Reusing it retrieves the same conversation after restarting.
        String conversationId = "console-learning";

        var unfinished = checkpointRepository.findInProgress(conversationId);

        if (unfinished.isPresent()) {
            InvestigationCheckpoint checkpoint = unfinished.get();

            try {
                // No new user question: continue the saved investigation.
                String answer = chatClient.prompt()
                        .advisors(advisor -> advisor
                                .param(
                                        ChatMemory.CONVERSATION_ID,
                                        conversationId
                                )
                                .param(
                                        BoundedToolCallAdvisor.RESUME_CHECKPOINT,
                                        checkpoint
                                ))
                        .call()
                        .content();

                System.out.println("Model answer: " + answer);

            } catch (AgentCallLimitException e) {
                System.out.println(e.getMessage());
            }
        }

        while (true) {
            System.out.print("Enter your question (or /bye to exit): ");

            if (!scanner.hasNextLine()) {
                break;
            }

            String question = scanner.nextLine().trim();

            if (question.equalsIgnoreCase("/bye")) {
                System.out.println("Goodbye!");
                break;
            }

            if (question.isBlank()) {
                continue;
            }

            try {
                String answer = chatClient.prompt()
                        .user(question)
                        .advisors(advisor -> advisor.param(
                                ChatMemory.CONVERSATION_ID,
                                conversationId
                        ))
                        .call()
                        .content();

                System.out.println("Model answer: " + answer);

            } catch (AgentCallLimitException e) {
                System.out.println(e.getMessage());
            } catch (CheckpointPauseException e) {
                System.out.println(e.getMessage());

                // Exit run(), leaving the checkpoint IN_PROGRESS.
                return;
            }
        }
    }
}