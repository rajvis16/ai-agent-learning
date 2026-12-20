    package org.example;

    import java.net.http.HttpTimeoutException;
    import java.time.Duration;
    import java.util.ArrayList;
    import java.util.List;
    import java.util.Map;

    import java.util.concurrent.ExecutorService;
    import java.util.concurrent.Executors;
    import java.util.concurrent.Future;
    import java.util.concurrent.TimeUnit;
    import java.util.concurrent.TimeoutException;
    import java.util.concurrent.ExecutionException;

    import java.nio.file.Files;
    import java.nio.file.Path;

    import java.nio.file.StandardCopyOption;

    import java.net.URI;
    import java.net.http.HttpClient;
    import java.net.http.HttpRequest;
    import java.net.http.HttpResponse;
    import java.util.Scanner;
    import java.util.concurrent.atomic.AtomicBoolean;

    import tools.jackson.databind.ObjectMapper;
    import tools.jackson.databind.JsonNode;

    /**
     * Demonstrates an agent harness around a model served by Ollama.
     * Maintains conversation context, validates and executes tool requests,
     * and sends tool results back through a bounded agent loop.

     * Limits model requests with a timeout and protects order-status lookups
     * with a timeout and one retry for temporary service failures.

     * The model proposes actions; the harness controls their execution.
     */
    public class OllamaToolCallingClient {

        private final static boolean simulateOrderServiceFailure = false;
        private static final boolean simulateSlowOrderService = false;
        private static final boolean simulateFirstOrderLookupFailure = false;

        private static final AtomicBoolean firstOrderLookup = new AtomicBoolean(true);

        private static String getOrderStatus(String orderId) throws InterruptedException {

            if (simulateFirstOrderLookupFailure && firstOrderLookup.compareAndSet(true, false)) {
                throw new OrderServiceUnavailableException("Simulated temporary service failure");
            }

            if (simulateOrderServiceFailure) {
                throw new OrderServiceUnavailableException("Order service is unavailable");
            }

            if (simulateSlowOrderService) {
                Thread.sleep(5_000); // Simulate a slow backend.
            }

            return switch (orderId) {
                case "456" -> "SHIPPED";
                case "789" -> "PROCESSING";
                default -> "NOT_FOUND";
            };
        }

        private static String getOrderStatusWithRetry(String orderId)
                throws InterruptedException {

            int maxAttempts = 2; // Initial attempt plus one retry.

            for (int attempt = 1; attempt <= maxAttempts; attempt++) {

                System.out.println("Order lookup attempt: " + attempt);

                try {
                    return getOrderStatus(orderId);

                } catch (OrderServiceUnavailableException e) {
                    if (attempt == maxAttempts) {
                        throw e;
                    }

                    System.out.println("Order service unavailable. Retrying once...");

                    Thread.sleep(200); // Brief pause before retrying.
                }
            }

            throw new IllegalStateException("Unexpected end of retry loop");
        }

        private static Map<String, Object> orderStatusTool() {
            return Map.of(
                    "type", "function",
                    "function", Map.of(
                            "name", "getOrderStatus",
                            "description", "Look up the current status of an order.",
                            "parameters", Map.of(
                                    "type", "object",
                                    "properties", Map.of(
                                            "orderId", Map.of(
                                                    "type", "string",
                                                    "description", "The order ID to look up."
                                            )
                                    ),
                                    "required", List.of("orderId")
                            )
                    )
            );
        }

        private static Map<String, Object> getShippingDetails(String orderId) {
            return switch (orderId) {
                case "456" -> Map.of(
                        "orderId", orderId,
                        "detailsAvailability", "AVAILABLE",
                        "carrier", "DemoCarrier",
                        "trackingNumber", "DEMO-456-TRACK"
                );
                case "789" -> Map.of(
                        "orderId", orderId,
                        "detailsAvailability", "NOT_AVAILABLE",
                        "message", "No shipping details are available for this order."
                );
                default -> Map.of(
                        "orderId", orderId,
                        "detailsAvailability", "ORDER_NOT_FOUND",
                        "message", "No matching order was found."
                );
            };
        }

        private static Map<String, Object> shippingDetailsTool() {
            return Map.of(
                    "type", "function",
                    "function", Map.of(
                            "name", "getShippingDetails",
                            "description", """
                            Look up shipping details for an order, including
                            the carrier and tracking number when available.
                            Use this for tracking or carrier questions.
                            For order status alone, use getOrderStatus.
                            """,
                            "parameters", Map.of(
                                    "type", "object",
                                    "properties", Map.of(
                                            "orderId", Map.of(
                                                    "type", "string",
                                                    "description", "The order ID to look up."
                                            )
                                    ),
                                    "required", List.of("orderId")
                            )
                    )
            );
        }

        private static List<String> getOrders(String customerId) {
            return switch (customerId) {
                case "123" -> List.of("456");
                case "124" -> List.of("789");
                default -> List.of();
            };
        }

        private static Map<String, Object> ordersTool() {
            return Map.of(
                    "type", "function",
                    "function", Map.of(
                            "name", "getOrders",
                            "description", """
                            Find the order IDs belonging to a customer.
                            Use this when a customer ID is provided but
                            the order IDs are not yet known.
                            Returns an empty list if no orders are found.
                            """,
                            "parameters", Map.of(
                                    "type", "object",
                                    "properties", Map.of(
                                            "customerId", Map.of(
                                                    "type", "string",
                                                    "description", "The customer ID to look up."
                                            )
                                    ),
                                    "required", List.of("customerId")
                            )
                    )
            );
        }

        private static void saveConversation(
                ObjectMapper objectMapper,
                List<Map<?, ?>> messages,
                String status,
                int modelCallsUsed
        ) throws Exception {

            Map<String, Object> checkpoint = Map.of(
                    "status", status,
                    "modelCallsUsed", modelCallsUsed,
                    "messages", messages
            );

            Path file = Path.of("conversation.json").toAbsolutePath();

            String json = objectMapper.writerWithDefaultPrettyPrinter()
                    .writeValueAsString(checkpoint);

            // Use the same directory so both files are on the same filesystem.
            Path temporaryFile = Files.createTempFile(
                    file.getParent(),
                    "conversation-",
                    ".tmp"
            );

            try {
                // Finish writing before touching the existing saved conversation.
                Files.writeString(temporaryFile, json);

                // Replace the saved file atomically.
                Files.move(
                        temporaryFile,
                        file,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING
                );

                System.out.println("Conversation saved to: " + file);

            } finally {
                // Remove the temporary file if writing or moving failed.
                Files.deleteIfExists(temporaryFile);
            }
        }

        private static LoadedCheckpoint loadConversation(ObjectMapper objectMapper, List<Map<?, ?>> messages)
                throws Exception {

            Path file = Path.of("conversation.json");

            if (!Files.exists(file)) {
                System.out.println("No saved conversation. Starting fresh.");
                return new LoadedCheckpoint("COMPLETED", 0);
            }

            JsonNode savedData = objectMapper.readTree(Files.readString(file));
            JsonNode savedMessages;

            String status = "COMPLETED";
            int modelCallsUsed = 0;

            if (savedData.isArray()) {
                // Support conversation files created before checkpoint metadata.
                savedMessages = savedData;

            } else if (savedData.isObject()) {
                status = savedData.path("status").asString("");

                if (!List.of("COMPLETED", "IN_PROGRESS", "STOPPED").contains(status)) {
                    throw new IllegalStateException(
                            "Invalid checkpoint status: " + status
                    );
                }

                JsonNode callsNode = savedData.path("modelCallsUsed");

                if (!callsNode.isIntegralNumber()
                        || !callsNode.canConvertToInt()) {
                    throw new IllegalStateException(
                            "modelCallsUsed must be an integer."
                    );
                }

                modelCallsUsed = callsNode.asInt();

                if (modelCallsUsed < 0 || modelCallsUsed > 5) {
                    throw new IllegalStateException(
                            "modelCallsUsed must be between 0 and 5."
                    );
                }

                if ("IN_PROGRESS".equals(status) && modelCallsUsed >= 5) {
                    throw new IllegalStateException(
                            "An IN_PROGRESS checkpoint must have remaining model calls."
                    );
                }

                savedMessages = savedData.path("messages");

            } else {
                throw new IllegalStateException("Invalid conversation file format.");
            }

            if (!savedMessages.isArray()) {
                throw new IllegalStateException(
                        "Saved messages must be a JSON array."
                );
            }

            int loadedCount = 0;

            for (JsonNode message : savedMessages) {
                // Keep the current system instructions supplied by our Java code.
                if ("system".equals(message.path("role").asString(""))) {
                    continue;
                }

                messages.add(objectMapper.treeToValue(message, Map.class));
                loadedCount++;
            }

            System.out.println("Loaded " + loadedCount + " saved conversation messages.");

            return new LoadedCheckpoint(status, modelCallsUsed);
        }

        public static void main(String[] args) throws Exception {

            Scanner scanner = new Scanner(System.in);

            ObjectMapper objectMapper = new ObjectMapper();

            // Keep the complete conversation for this session.
            List<Map<?, ?>> messages = new ArrayList<>();
            messages.add(Map.of(
                    "role", "system",
                    "content", """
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
                """
            ));

            LoadedCheckpoint loadedCheckpoint;

            try {
                loadedCheckpoint = loadConversation(objectMapper, messages);
            } catch (Exception e) {
                System.err.println("Could not load conversation.json: " + e.getMessage());
                System.err.println("The saved file has not been changed. "
                                + "Restore it or move it aside before restarting.");
                return;
            }

            System.out.println(
                    "Checkpoint status: " + loadedCheckpoint.status()
                            + ", model calls used: "
                            + loadedCheckpoint.modelCallsUsed());

            try (HttpClient client = HttpClient.newHttpClient();
                 ExecutorService toolExecutor = Executors.newSingleThreadExecutor()) {

                boolean resumePending =
                        "IN_PROGRESS".equals(loadedCheckpoint.status());

                while (true) {
                    int modelCallsUsed = 0;

                    if (resumePending) {
                        // Continue the saved question without asking the user again.
                        modelCallsUsed = loadedCheckpoint.modelCallsUsed();
                        resumePending = false;

                        System.out.println(
                                "Resuming investigation after "
                                        + modelCallsUsed + " saved model calls."
                        );

                    } else {
                        System.out.print("Enter your question (or /bye to exit): ");

                        if (!scanner.hasNextLine()) {
                            break;
                        }

                        String question = scanner.nextLine();

                        if (question.equalsIgnoreCase("/bye")) {
                            System.out.println("Goodbye!");
                            break;
                        }

                        if (question.isBlank()) {
                            continue;
                        }

                        messages.add(Map.of(
                                "role", "user",
                                "content", question
                        ));
                    }
                    int maxModelCalls = 5;
                    boolean answered = false;
                    boolean modelCallTimedOut = false;

                    for (int step = modelCallsUsed + 1; step <= maxModelCalls; step++) {

                        System.out.println("Agent step: " + step);


                        Map<String, Object> requestData = Map.of(
                                "model", "qwen3:4b-instruct",
                                "messages", messages,
                                "tools", List.of(orderStatusTool(), shippingDetailsTool(), ordersTool()),
                                "stream", false,
                                "think", false,
                                // Temperature controls randomness; it is not a probability or limited to 0–1.
                                // 0: choose the highest-scoring next token.
                                // 0.2: low randomness;
                                // 1: original probabilities;
                                // 1.5–2: more randomness.
                                // We use 0 to make tool calls more consistent, but mistakes are still possible.
                                "options", Map.of("temperature", 0)
                        );

                        String requestBody = objectMapper.writeValueAsString(requestData);

                        System.out.println("Request JSON: " + requestBody);


                        HttpRequest request = HttpRequest.newBuilder()
                                .uri(URI.create("http://localhost:11434/api/chat"))
                                .timeout(Duration.ofSeconds(60))
                                .header("Content-Type", "application/json")
                                .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                                .build();

                        HttpResponse<String> response;

                        try {
                            response = client.send(
                                    request,
                                    HttpResponse.BodyHandlers.ofString()
                            );
                        } catch (HttpTimeoutException e) {
                            System.out.println(
                                    "The model request timed out. "
                                            + "This investigation could not be completed."
                            );

                            // Count the timed-out request and prevent automatic resuming.
                            saveConversation(objectMapper, messages, "STOPPED", step);

                            modelCallTimedOut = true;
                            break;
                        }

                        System.out.println("HTTP status: " + response.statusCode());
                        System.out.println("Response JSON: " + response.body());

                        if (response.statusCode() != 200) {
                            throw new IllegalStateException("Ollama returned HTTP " + response.statusCode());
                        }

                        JsonNode root = objectMapper.readTree(response.body());

                        Map<?, ?> assistantMessage = objectMapper.treeToValue(
                                root.path("message"),
                                Map.class
                        );
                        messages.add(assistantMessage);

                        JsonNode toolCalls = root.path("message").path("tool_calls");

                        // No tool requested: display the model's answer and finish.
                        if (toolCalls.isMissingNode() || (toolCalls.isArray() && toolCalls.isEmpty())) {

                            String answer = root.path("message")
                                    .path("content")
                                    .asString("");

                            System.out.println("Model answer: " + answer);

                            // The assistant message was already added to messages above.
                            saveConversation(objectMapper, messages, "COMPLETED", step);

                            answered = true;
                            break;
                        }

                        if (!toolCalls.isArray()) {
                            throw new IllegalStateException("Expected tool_calls to be an array.");
                        }

                        for (JsonNode toolCall : toolCalls) {

                            JsonNode function = toolCall.path("function");

                            String toolName = function.path("name").asString("");

                            String argumentName = switch (toolName) {
                                case "getOrders" -> "customerId";
                                case "getOrderStatus", "getShippingDetails" -> "orderId";
                                default -> throw new IllegalArgumentException(
                                        "Unknown tool: " + toolName
                                );
                            };

                            JsonNode argumentNode = function.path("arguments").path(argumentName);

                            if (!argumentNode.isString() || argumentNode.asString().isBlank()) {
                                throw new IllegalArgumentException(
                                        toolName + " requires a nonblank string " + argumentName
                                );
                            }

                            String argumentValue = argumentNode.asString();

                            String toolResult = switch (toolName) {

                                case "getOrders" -> objectMapper.writeValueAsString(getOrders(argumentValue));

                                case "getOrderStatus" -> {
                                    Future<String> future = toolExecutor.submit(() -> getOrderStatusWithRetry(argumentValue));

                                    try {
                                        yield future.get(2, TimeUnit.SECONDS);

                                    } catch (TimeoutException e) {
                                        // Request interruption of the worker; cancellation is cooperative.
                                        future.cancel(true);

                                        System.err.println("Order lookup timed out: " + argumentValue);

                                        yield objectMapper.writeValueAsString(Map.of(
                                                "orderId", argumentValue,
                                                "error", "ORDER_LOOKUP_TIMEOUT",
                                                "message",
                                                "The order lookup timed out. The order status is unknown."
                                        ));

                                    } catch (ExecutionException e) {
                                        // Exceptions from the worker arrive wrapped in ExecutionException.
                                        if (!(e.getCause() instanceof OrderServiceUnavailableException)) {
                                            throw e;
                                        }

                                        System.err.println(
                                                "Order lookup failed: " + e.getCause().getMessage()
                                        );

                                        yield objectMapper.writeValueAsString(Map.of(
                                                "orderId", argumentValue,
                                                "error", "ORDER_LOOKUP_FAILED",
                                                "message",
                                                "Order service is unavailable. The order status is unknown."
                                        ));

                                    } catch (InterruptedException e) {
                                        future.cancel(true);
                                        Thread.currentThread().interrupt();
                                        throw e;
                                    }
                                }

                                case "getShippingDetails" -> objectMapper.writeValueAsString(
                                        getShippingDetails(argumentValue)
                                );

                                default -> throw new IllegalArgumentException(
                                        "Unknown tool: " + toolName
                                );
                            };

                            System.out.println("Executed tool: " + toolName);
                            System.out.println(argumentName + ": " + argumentValue);
                            System.out.println("Tool result: " + toolResult);
                            Map<String, Object> toolMessage = Map.of(
                                    "role", "tool",
                                    "tool_name", toolName,
                                    "content", toolResult
                            );

                            messages.add(toolMessage);
                        } // End tool-execution loop.

                        // All requested tools have returned; save before the next model call.
                        // If the call budget is exhausted, do not mark this as resumable.
                        String status = step < maxModelCalls ? "IN_PROGRESS" : "STOPPED";
                        saveConversation(objectMapper, messages, status, step);


                    } // End bounded agent loop.

                    if (!answered && !modelCallTimedOut) {
                        System.out.println(
                                "Agent stopped after " + maxModelCalls
                                        + " model calls without a final answer."
                        );
                    }
                } // End console loop.

            } // Close HttpClient.

        } // End main.

        private record LoadedCheckpoint(
                String status,
                int modelCallsUsed
        ) {
        }

        private static class OrderServiceUnavailableException
                extends IllegalStateException {

            OrderServiceUnavailableException(String message) {
                super(message);
            }
        }

    } // End Main class.
