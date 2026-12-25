package org.example.springai;

import java.util.List;
import java.util.Map;

import org.example.springai.exception.OrderServiceUnavailableException;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

@Component
public class OrderTools {

    private static final boolean SIMULATE_ORDER_SERVICE_FAILURE = false;

    @Tool(description = "Look up the current status of an order.")
    public String getOrderStatus(
            @ToolParam(description = "The order ID to look up.")
            String orderId) {

        if (orderId == null || orderId.isBlank()) {
            throw new IllegalArgumentException("orderId must be a nonblank string");
        }

        if (SIMULATE_ORDER_SERVICE_FAILURE) {
            throw new OrderServiceUnavailableException("Simulated order service failure");
        }

        String status = switch (orderId) {
            case "456" -> "SHIPPED";
            case "789" -> "PROCESSING";
            default -> "NOT_FOUND";
        };

        System.out.println("Executed getOrderStatus: orderId="+ orderId + ", result=" + status);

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
}