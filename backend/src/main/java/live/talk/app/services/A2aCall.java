package live.talk.app.services;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import org.a2aproject.sdk.client.Client;
import org.a2aproject.sdk.client.ClientEvent;
import org.a2aproject.sdk.client.TaskEvent;
import org.a2aproject.sdk.client.TaskUpdateEvent;
import org.a2aproject.sdk.client.config.ClientConfig;
import org.a2aproject.sdk.client.http.A2ACardResolver;
import org.a2aproject.sdk.client.transport.jsonrpc.JSONRPCTransport;
import org.a2aproject.sdk.client.transport.jsonrpc.JSONRPCTransportConfig;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallContext;
import org.a2aproject.sdk.spec.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Our side of one A2A call, for any remote agent: read its card, send the message, follow its task to a stop. */
final class A2aCall {
    private static final int TIMEOUT_SECONDS = 15;
    private static final Logger log = LoggerFactory.getLogger(A2aCall.class);

    static PartnerDesk.Exchange send(String baseUrl, String token, String agentName, Message message, String action, Trace trace) {
        var http = new RecordingA2AHttpClient();
        var states = Collections.synchronizedList(new ArrayList<PartnerDesk.State>());
        var task = new Task[1];
        var failure = new Throwable[1];
        var finished = new CountDownLatch(1);
        long began = System.nanoTime();
        try {
            AgentCard card = A2ACardResolver.builder().baseUrl(baseUrl).httpClient(http).build().getAgentCard();
            try (Client client = Client.builder(card)
                    .clientConfig(new ClientConfig.Builder().setStreaming(true).build())
                    .withTransport(JSONRPCTransport.class, new JSONRPCTransportConfig(http))
                    .build()) {
                client.sendMessage(message, List.of((ClientEvent event, AgentCard from) -> {
                    Task current = event instanceof TaskEvent e ? e.getTask()
                            : event instanceof TaskUpdateEvent u ? u.getTask() : null;
                    if (current == null) return;
                    task[0] = current;
                    TaskState state = current.status().state();
                    PartnerDesk.State seen = new PartnerDesk.State(name(state), text(current.status().message()),
                            (System.nanoTime() - began) / 1_000_000);
                    synchronized (states) {
                        if (states.isEmpty() || !states.getLast().state().equals(seen.state())) states.add(seen);
                    }
                    if (state.isFinal() || state.isInterrupted()) finished.countDown();
                }), error -> {
                    // the SDK also reports the normal end of a stream here, with no error
                    failure[0] = error;
                    finished.countDown();
                }, new ClientCallContext(Map.of(), Map.of("Authorization", "Bearer " + token)));
                if (!finished.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) throw new IllegalStateException("timeout");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unreachable(agentName, action, e, trace);
        } catch (Exception e) {
            throw unreachable(agentName, action, e, trace);
        }
        Task result = task[0];
        if (result == null || !(result.status().state().isFinal() || result.status().state().isInterrupted()))
            throw unreachable(agentName, action, failure[0], trace);
        trace.log(agentName + " (A2A)", action, result.status().state() != TaskState.TASK_STATE_REJECTED);
        return new PartnerDesk.Exchange(result.id(), result.contextId(), name(result.status().state()),
                text(result.status().message()), List.copyOf(states), receipt(result), http.wire());
    }

    private static RuleException unreachable(String agentName, String action, Throwable cause, Trace trace) {
        log.warn("A2A call failed: {}", cause == null ? "no final state" : cause.getClass().getSimpleName());
        trace.log(agentName + " (A2A)", action, false);
        return new RuleException("The " + agentName + " did not answer. Nothing was changed.");
    }

    static String name(TaskState state) {
        return state.name().replace("TASK_STATE_", "").toLowerCase().replace('_', '-');
    }

    static String text(Message message) {
        if (message == null) return "";
        return message.parts().stream().filter(p -> p instanceof TextPart).map(p -> ((TextPart) p).text())
                .collect(java.util.stream.Collectors.joining(" "));
    }

    static Map<?, ?> receipt(Task task) {
        if (task.artifacts() != null)
            for (Artifact artifact : task.artifacts())
                for (Part<?> part : artifact.parts())
                    if (part instanceof DataPart d && d.data() instanceof Map<?, ?> map) return map;
        return null;
    }

    private A2aCall() {}
}
