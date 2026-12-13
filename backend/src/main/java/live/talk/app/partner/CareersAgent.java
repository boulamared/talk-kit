package live.talk.app.partner;

import java.util.Base64;
import java.util.List;
import java.util.Map;
import live.talk.app.core.RuleException;
import live.talk.app.services.Applications;
import org.a2aproject.sdk.server.agentexecution.AgentExecutor;
import org.a2aproject.sdk.server.agentexecution.RequestContext;
import org.a2aproject.sdk.server.tasks.AgentEmitter;
import org.a2aproject.sdk.spec.*;

/**
 * "Acme Careers Agent": receives a CV and a few words, keeps them for the speaker, and deletes them on request
 * or after thirty days. A small scripted program, not an AI model, and it never reads the file's contents.
 * All it knows arrives in the A2A message.
 */
class CareersAgent implements AgentExecutor {
    private final Applications applications;

    CareersAgent(Applications applications) {
        this.applications = applications;
    }

    @Override
    public void execute(RequestContext context, AgentEmitter task) {
        Message message = context.getMessage();
        Map<?, ?> data = data(message);
        // no history is kept on the task: it would hold a copy of the file
        task.addTask(task.taskBuilder().status(new TaskStatus(TaskState.TASK_STATE_SUBMITTED)).build());
        String session = String.valueOf(data.get("session"));
        try {
            if ("submit-application".equals(data.get("skill"))) {
                task.startWork(say(task, "Checking the file."));
                FileWithBytes file = file(message);
                if (file == null) throw new RuleException("No file came with the application.");
                String id = applications.save(session, String.valueOf(data.get("path")), text(message), file.name(),
                        file.mimeType(), Base64.getDecoder().decode(file.bytes()));
                task.addArtifact(List.<Part<?>>of(new DataPart(Map.of(
                        "application", id, "file", file.name(), "keptDays", Applications.KEEP_DAYS,
                        "whoCanOpenIt", "the speaker", "sentToAcme", "not automatically"))), null, "application-receipt", null);
                task.complete(say(task, "Received. It is kept for the speaker for " + Applications.KEEP_DAYS + " days, and you can delete it any time."));
            } else if ("withdraw-application".equals(data.get("skill"))) {
                boolean gone = applications.withdraw(session, String.valueOf(data.get("application")));
                if (!gone) throw new RuleException("I have no such application from you.");
                task.complete(say(task, "Deleted."));
            } else {
                task.reject(say(task, "I only handle applications."));
            }
        } catch (RuleException | IllegalArgumentException e) {
            task.reject(say(task, e instanceof RuleException ? e.getMessage() : "The file could not be read."));
        }
    }

    @Override
    public void cancel(RequestContext context, AgentEmitter task) {
        task.cancel();
    }

    private static FileWithBytes file(Message message) {
        for (Part<?> part : message.parts())
            if (part instanceof FilePart f && f.file() instanceof FileWithBytes bytes) return bytes;
        return null;
    }

    private static String text(Message message) {
        return message.parts().stream().filter(p -> p instanceof TextPart).map(p -> ((TextPart) p).text())
                .collect(java.util.stream.Collectors.joining(" "));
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
}
