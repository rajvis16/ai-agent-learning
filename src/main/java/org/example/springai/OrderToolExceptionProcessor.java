package org.example.springai;

import org.example.springai.exception.OrderLookupTimeoutException;
import org.example.springai.exception.OrderServiceUnavailableException;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.ai.tool.execution.ToolExecutionExceptionProcessor;
import org.springframework.stereotype.Component;

/**
 * Converts expected order-service failures into tool results
 * that the model can use when composing its answer.
 */
@Component
public class OrderToolExceptionProcessor implements ToolExecutionExceptionProcessor {

    @Override
    public String process(ToolExecutionException exception) {

        // Spring AI wraps the exception thrown by our tool.
        Throwable cause = exception.getCause();

        if (cause instanceof OrderServiceUnavailableException) {
            System.out.println("Order service unavailable. Returning failure to the model.");

            return """
                    ORDER_LOOKUP_FAILED:
                    The order service is unavailable.
                    The order status is unknown.
                    """;
        }

        if (cause instanceof OrderLookupTimeoutException) {
            System.out.println("Order lookup timed out. Returning failure to the model.");

            return """
                    ORDER_LOOKUP_TIMEOUT:
                    The order lookup did not complete within the time limit.
                    The order status is unknown.
                    """;
        }

        // Unexpected failures should propagate for Java to handle.
        throw exception;
    }
}