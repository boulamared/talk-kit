package live.talk.app.partner;

import java.util.List;
import java.util.Map;
import live.talk.app.core.RuleException;
import live.talk.app.services.CompanyService;
import live.talk.app.services.Signups;
import org.a2aproject.sdk.server.agentexecution.AgentExecutor;
import org.a2aproject.sdk.server.agentexecution.RequestContext;
import org.a2aproject.sdk.server.tasks.AgentEmitter;
import org.a2aproject.sdk.spec.*;

/** "Acme Events Agent": keeps the list of each talk. A small scripted program with no personal data at all. */
class EventsAgent implements AgentExecutor {
    private final Signups signups;
    private final CompanyService company;

    EventsAgent(Signups signups, CompanyService company) {
        this.signups = signups;
        this.company = company;
    }

    @Override
    public void execute(RequestContext context, AgentEmitter task) {
        Map<?, ?> data = data(context.getMessage());
        task.addTask(task.taskBuilder().status(new TaskStatus(TaskState.TASK_STATE_SUBMITTED))
                .history(List.of(context.getMessage())).build());
        if (!"sign-up".equals(data.get("skill"))) {
            task.reject(say(task, "I only keep the list of people for a talk."));
            return;
        }
        try {
            task.startWork(say(task, "Adding you to the list."));
            String id = String.valueOf(data.get("talkId"));
            CompanyService.Talk talk = company.talk(id);
            signups.add(id, String.valueOf(data.get("session")));
            task.addArtifact(List.<Part<?>>of(new DataPart(Map.of(
                    "talk", talk.title(), "date", talk.date(), "status", "on the list",
                    "calendar", "/api/talks/" + id + ".ics"))), null, "sign-up-receipt", null);
            task.complete(say(task, "You are on the list for “" + talk.title() + "”. Your calendar entry is ready."));
        } catch (RuleException e) {
            task.reject(say(task, e.getMessage()));
        }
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
}
