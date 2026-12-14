# Manual Test Scenarios

Start a fresh application run for each scenario.
Keep all simulation flags false unless specified.

## 1. Successful order lookup

Question: What is the status of order 456?

Expected:
- One order lookup attempt.
- Tool returns SHIPPED.
- Model reports that order 456 has shipped.

Actual: Passed.

## 2. Order not found

Question: What is the status of order 999?

Expected:
- One order lookup attempt.
- Tool returns NOT_FOUND.
- No retry.
- Model reports no matching order without inventing a reason.

Actual: Passed.

## 3. Temporary service failure

Setup: simulateFirstOrderLookupFailure = true

Question: What is the status of order 456?

Expected:
- First attempt fails.
- Second attempt succeeds.
- Final tool result is SHIPPED.
- Model reports that order 456 has shipped.

Actual: Passed.

## 4. Persistent service failure

Setup: simulateOrderServiceFailure = true

Question: What is the status of order 456?

Expected:
- Exactly two lookup attempts.
- Final tool result contains ORDER_LOOKUP_FAILED.
- Model explains that the status could not be retrieved.

Actual: Passed.

## 5. Slow order service

Setup: simulateSlowOrderService = true

Question: What is the status of order 456?

Expected:
- Harness stops waiting for the tool after approximately two seconds.
- Tool result contains ORDER_LOOKUP_TIMEOUT.
- Model reports that the status is unknown.
- Console remains usable.

Actual: Passed after retry support was added. One attempt timed out,
ORDER_LOOKUP_TIMEOUT was returned, and the model reported the status
as unknown. Console remained usable.

## Conversation persistence and atomic save

Setup: All simulation flags are false.

Steps:
1. Start without conversation.json.
2. Ask for the status of order 456.
3. Confirm the conversation is saved, then exit.
4. Restart and ask: What order were we discussing?
5. Confirm the updated conversation is saved again.

Expected:
- Missing file starts a fresh session.
- Restart loads four saved conversation messages.
- Model identifies order 456.
- Saving replaces the existing file successfully.

Actual: Passed.
Note: Interruption during writing has not been tested.
