package org.example.springai.checkpoint;

/**
 * State required to resume one investigation at a saved boundary.

 * messagesJson contains the complete model conversation at that point,
 * including assistant tool requests and their tool results.
 */
public record InvestigationCheckpoint(
        String investigationId,
        String conversationId,
        InvestigationStatus status,
        int modelCallsUsed,
        String messagesJson
) {}