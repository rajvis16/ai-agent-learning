package org.example.springai;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

@Component
public class OrderTools {

    @Tool(description = "Look up the current status of an order.")
    public String getOrderStatus(
            @ToolParam(description = "The order ID to look up.")
            String orderId) {

        if (orderId == null || orderId.isBlank()) {
            throw new IllegalArgumentException(
                    "orderId must be a nonblank string"
            );
        }

        String status = switch (orderId) {
            case "456" -> "SHIPPED";
            case "789" -> "PROCESSING";
            default -> "NOT_FOUND";
        };

        System.out.println(
                "Executed getOrderStatus: orderId="
                        + orderId + ", result=" + status
        );

        return status;
    }
}