package org.example.springai;

import java.util.List;
import java.util.Map;
import java.util.concurrent.*;

import jakarta.annotation.PreDestroy;
import org.example.springai.exception.OrderLookupTimeoutException;
import org.example.springai.exception.OrderServiceUnavailableException;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

@Component
public class OrderTools {

    private static final boolean SIMULATE_ORDER_SERVICE_FAILURE = false;
    private static final boolean SIMULATE_SLOW_ORDER_SERVICE = false;

    private static final long ORDER_LOOKUP_TIMEOUT_SECONDS = 2;

    // Owned by this Spring component and reused across tool calls.
    private final ExecutorService orderLookupExecutor = Executors.newVirtualThreadPerTaskExecutor();

    @Tool(description = "Look up the current status of an order.")
    public String getOrderStatus(
            @ToolParam(description = "The order ID to look up.")
            String orderId) {

        if (orderId == null || orderId.isBlank()) {
            throw new IllegalArgumentException("orderId must be a nonblank string");
        }

        Future<String> future = orderLookupExecutor.submit(() -> lookupOrderStatus(orderId));

        // Wait at most two seconds for the backend result.
        String status;
        try {
            status = future.get(ORDER_LOOKUP_TIMEOUT_SECONDS, TimeUnit.SECONDS);

            System.out.println("Executed getOrderStatus: orderId="+ orderId + ", result=" + status);
        } catch (TimeoutException e) {
            // Request interruption of the task; cancellation is cooperative.
            future.cancel(true);

            throw new OrderLookupTimeoutException("Order lookup timed out for order " + orderId, e);

        } catch (ExecutionException e) {
            // Future wraps exceptions thrown by the backend task.
            // Unwrap them so our processor sees the original failure.
            Throwable cause = e.getCause();

            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }

            if (cause instanceof Error error) {
                throw error;
            }

            throw new IllegalStateException("Order lookup failed unexpectedly", cause);

        } catch (InterruptedException e) {
            future.cancel(true);

            // Preserve interruption so callers can respond to cancellation.
            Thread.currentThread().interrupt();

            throw new IllegalStateException("Interrupted while waiting for the order lookup", e);
        }

        return status;
    }

    @Tool(description = """
        Find the order IDs belonging to a customer.
        Use this when a customer ID is provided but the order IDs
        are not yet known. Returns an empty list if none are found.
        """)
    public List<String> getOrders(
            @ToolParam(description = "The customer ID to look up.")
            String customerId) {

        if (customerId == null || customerId.isBlank()) {
            throw new IllegalArgumentException(
                    "customerId must be a nonblank string"
            );
        }

        List<String> orders = switch (customerId) {
            case "123" -> List.of("456");
            case "124" -> List.of("789");
            default -> List.of();
        };

        System.out.println(
                "Executed getOrders: customerId="
                        + customerId + ", result=" + orders
        );

        return orders;
    }

    @Tool(description = """
        Look up shipping details for an order, including carrier
        and tracking number when available.
        For order status alone, use getOrderStatus.
        """)
    public Map<String, Object> getShippingDetails(
            @ToolParam(description = "The order ID to look up.")
            String orderId) {

        if (orderId == null || orderId.isBlank()) {
            throw new IllegalArgumentException(
                    "orderId must be a nonblank string"
            );
        }

        Map<String, Object> details = switch (orderId) {
            case "456" -> Map.of(
                    "orderId", orderId,
                    "detailsAvailability", "AVAILABLE",
                    "carrier", "DemoCarrier",
                    "trackingNumber", "DEMO-456-TRACK"
            );
            case "789" -> Map.of(
                    "orderId", orderId,
                    "detailsAvailability", "NOT_AVAILABLE",
                    "message", "No shipping details are available."
            );
            default -> Map.of(
                    "orderId", orderId,
                    "detailsAvailability", "ORDER_NOT_FOUND",
                    "message", "No matching order was found."
            );
        };

        System.out.println(
                "Executed getShippingDetails: orderId="
                        + orderId + ", result=" + details
        );

        return details;
    }

    private String lookupOrderStatus(String orderId) throws InterruptedException {

        if (SIMULATE_ORDER_SERVICE_FAILURE) {
            throw new OrderServiceUnavailableException("Simulated order service failure");
        }

        if (SIMULATE_SLOW_ORDER_SERVICE) {
            Thread.sleep(5_000);
        }

        return switch (orderId) {
            case "456" -> "SHIPPED";
            case "789" -> "PROCESSING";
            default -> "NOT_FOUND";
        };
    }

    @PreDestroy
    public void shutdown() {
        orderLookupExecutor.shutdownNow();
    }
}