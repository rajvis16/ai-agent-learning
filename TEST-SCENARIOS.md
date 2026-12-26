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

## Resume an unfinished investigation after restart

Setup:
- All service simulation flags are false.
- Start with no conversation.json; move any existing file aside.
- Temporarily exit main() immediately after saving the first
  tool-result checkpoint.

Question: What is the status of order 456?

Steps:
1. Run the application.
2. Confirm getOrderStatus("456") returns SHIPPED.
3. Let the temporary test block exit the application after saving.
4. Confirm conversation.json contains:
    - status: IN_PROGRESS
    - modelCallsUsed: 1
    - The original question, tool request, and SHIPPED result.
5. Remove the temporary exit block.
6. Run the application again without changing conversation.json.

Expected:
- Startup loads the unfinished checkpoint.
- Investigation resumes automatically at agent step 2.
- No new user question is required.
- The saved tool result is reused without executing the lookup again.
- The model reports that order 456 is SHIPPED.
- The console accepts another question.
- The final checkpoint contains status COMPLETED and modelCallsUsed 2.

Actual:
- Passed: automatic resume at step 2, saved result reused,
  correct final answer, and console prompt restored.
- Final checkpoint fields: pending inspection.

Scope:
- Verified restart after a saved tool-result checkpoint.
- Does not test interruption during tool execution or file writing.

Cleanup:
- Ensure the temporary exit block is removed.
- Keep runtime conversation files out of Git.

## Spring AI: Order-service failure handling

### Service unavailable

- Setup: Set SIMULATE_ORDER_SERVICE_FAILURE to true.
- Start a fresh application.
- Question: What is the status of order 456?
- Expected:
    - The tool throws OrderServiceUnavailableException.
    - OrderToolExceptionProcessor converts it into an ORDER_LOOKUP_FAILED tool result.
    - The model explains that the service is unavailable and the status is unknown.
    - No status is invented; the failure is not reported as NOT_FOUND.
- Actual: Matched expectations. Final answer received after two model calls.
- Result: PASS.

### Healthy service

- Setup: Set SIMULATE_ORDER_SERVICE_FAILURE to false.
- Start a fresh application.
- Question: What is the status of order 456?
- Expected:
    - getOrderStatus returns SHIPPED.
    - The model reports SHIPPED.
- Actual: Matched expectations. Final answer received after two model calls.
- Result: PASS.

Simulation flag restored to false after testing.

## Spring AI: Order lookup timeout

- Question: status of order 456
- Timeout setup: service failure flag false; slow-service flag true.
- Expected: Return ORDER_LOOKUP_TIMEOUT; explain that status is unknown.
- Actual: "The lookup for order 456 timed out, so its status is unknown."
- Result: PASS after prompt refinement.
- Earlier runs added an unsupported claim that no further action was possible.

### Healthy-service regression

- Setup: Both simulation flags false; fresh application.
- Expected: Return and report SHIPPED.
- Actual: Tool returned SHIPPED; model reported SHIPPED.
- Result: PASS.

Both simulation flags restored to false.

## Spring AI: Persistent conversation memory

- Storage: H2 file database at ./data/chat-memory.
- Conversation ID: console-learning.
- First run: Asked for order 456's status; received SHIPPED.
- Exited with /bye and restarted the application.
- Second run: Asked "What order were we discussing?"
- Actual: "We were discussing order 456." No tool call was needed.
- Result: PASS.
- Scope: Conversation recall after restart; not interrupted-workflow recovery.

## Spring AI: Checkpoint recovery across application restarts

### Setup

- Use conversation ID: checkpoint-recovery-test.
- Keep service-failure and slow-service simulation flags false.
- Enable SIMULATE_PAUSE_AFTER_FIRST_TOOL_BATCH.

### First run: Save and pause

Question:
"Find the orders for customer 123, then give me their carrier and tracking number."

Expected:
- getOrders("123") returns ["456"].
- Save an IN_PROGRESS checkpoint with one model call used.
- Exit after saving, before the shipping lookup.

Actual:
- getOrders returned ["456"].
- Saved four messages with one model call used.
- Printed the test-pause message and exited.
- Shipping lookup did not execute.

Result: PASS.

### Second run: Resume and complete

Setup:
- Disable SIMULATE_PAUSE_AFTER_FIRST_TOOL_BATCH.
- Keep the same conversation ID and database.
- Restart without entering another question.

Expected:
- Automatically load the unfinished checkpoint.
- Preserve the investigation ID and model-call count.
- Continue at agent step 2.
- Use the saved getOrders result without repeating that lookup.
- Retrieve shipping details and produce a final answer.
- Mark the investigation COMPLETED.

Actual:
- Resumed the same investigation after one saved model call.
- Continued at step 2 and called getShippingDetails("456").
- getOrders was not repeated.
- Reported DemoCarrier and DEMO-456-TRACK.
- Saved COMPLETED with three total model calls and seven messages.

Result: PASS.

### Scope and limitations

- Verified recovery from a controlled exit at a saved tool-batch boundary.
- Did not test an abrupt crash during tool execution or database writes.
- Does not guarantee exactly-once tool execution.
- Unsaved work after the latest checkpoint may be repeated.
- Only read-only tools were used.

### Cleanup

- Restore SIMULATE_PAUSE_AFTER_FIRST_TOOL_BATCH to false.
- Restore conversation ID to console-learning.