package live.talk.app.partner;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.a2aproject.sdk.server.agentexecution.AgentExecutor;
import org.a2aproject.sdk.server.agentexecution.RequestContext;
import org.a2aproject.sdk.server.tasks.AgentEmitter;
import org.a2aproject.sdk.spec.DataPart;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.Part;
import org.a2aproject.sdk.spec.TaskState;
import org.a2aproject.sdk.spec.TaskStatus;
import org.a2aproject.sdk.spec.TextPart;

/**
 * "Partner Billing Agent": the other company in the demo. It is a small scripted program, not an AI model;
 * A2A treats a remote agent as opaque, so the caller cannot tell and does not need to. It shares nothing
 * with our services: all it knows arrives in A2A messages. Everything it records is made up.
 */
class PartnerAgent implements AgentExecutor {
    static final String INVOICE = "2026-10";
    static final int AMOUNT = 80;

    @Override
    public void execute(RequestContext context, AgentEmitter task) {
        Map<?, ?> data = data(context.getMessage());
        if (context.getTask() == null) {
            // a new task's first event is the task itself
            task.addTask(task.taskBuilder().status(new TaskStatus(TaskState.TASK_STATE_SUBMITTED))
                    .history(List.of(context.getMessage())).build());
            task.startWork(say(task, "Checking the charge in our records."));
            if (!INVOICE.equals(data.get("invoiceId"))) {
                task.reject(say(task, "I have no charge to dispute on that invoice."));
                return;
            }
            task.requiresInput(say(task, "I found the " + AMOUNT + " MAD charge for the 5GB data bundle. I can credit "
                    + AMOUNT + " MAD and stop the bundle's monthly renewal. Do you accept?",
                    Map.of("offer", Map.of("creditMad", AMOUNT, "stopRenewal", true), "answers", List.of("accept", "decline"))));
            return;
        }
        if (context.getTask().status().state() != TaskState.TASK_STATE_INPUT_REQUIRED) {
            task.reject(say(task, "This task is not waiting for an answer."));
            return;
        }
        Object decision = data.get("decision");
        if (!"accept".equals(decision) && !"decline".equals(decision)) {
            task.requiresInput(say(task, "Please answer accept or decline."));
            return;
        }
        boolean accepted = "accept".equals(decision);
        task.startWork(say(task, accepted ? "Recording the credit." : "Closing the dispute."));
        task.addArtifact(List.<Part<?>>of(new DataPart(Map.of(
                        "dispute", "DSP-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                        "outcome", accepted ? "accepted" : "declined",
                        "creditMad", accepted ? AMOUNT : 0,
                        "bundleRenewal", accepted ? "stopped" : "unchanged",
                        "note", "Demo only: no real account changed."))),
                null, "dispute-receipt", null);
        task.complete(say(task, accepted ? "Done: " + AMOUNT + " MAD credit recorded and renewal stopped."
                : "Closed without a credit. Nothing changed."));
    }

    @Override
    public void cancel(RequestContext context, AgentEmitter task) {
        task.cancel();
    }

    private static Map<?, ?> data(Message message) {
        if (message != null)
            for (Part<?> part : message.parts())
                if (part instanceof DataPart d && d.data() instanceof Map<?, ?> map) return map;
        return Map.of();
    }

    private static Message say(AgentEmitter task, String text) {
        return task.newAgentMessage(List.<Part<?>>of(new TextPart(text)), null);
    }

    private static Message say(AgentEmitter task, String text, Map<String, Object> data) {
        return task.newAgentMessage(List.<Part<?>>of(new TextPart(text), new DataPart(data)), null);
    }
}
