package live.talk.app.partner;

import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Flow;
import org.a2aproject.sdk.grpc.utils.JSONRPCUtils;
import org.a2aproject.sdk.grpc.utils.ProtoUtils;
import org.a2aproject.sdk.jsonrpc.common.json.JsonUtil;
import org.a2aproject.sdk.jsonrpc.common.wrappers.*;
import org.a2aproject.sdk.server.ServerCallContext;
import org.a2aproject.sdk.server.auth.UnauthenticatedUser;
import org.a2aproject.sdk.server.events.InMemoryQueueManager;
import org.a2aproject.sdk.server.events.MainEventBus;
import org.a2aproject.sdk.server.events.MainEventBusProcessor;
import org.a2aproject.sdk.server.requesthandlers.DefaultRequestHandler;
import org.a2aproject.sdk.server.tasks.InMemoryPushNotificationConfigStore;
import org.a2aproject.sdk.server.tasks.PushNotificationSender;
import org.a2aproject.sdk.spec.*;
import org.a2aproject.sdk.transport.jsonrpc.handler.JSONRPCHandler;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.a2aproject.sdk.server.agentexecution.AgentExecutor;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * The partner agent's A2A server (JSON-RPC binding) built on the official SDK: SendMessage,
 * SendStreamingMessage, GetTask and CancelTask. The Agent Card is public; tasks need the partner's bearer
 * token, which only our front agent holds, standing in for credentials two companies would exchange. In a
 * real setup this would be another service at its own domain; here it shares the process, nothing else.
 */
public abstract class A2aEndpoint {
    private final String path;
    private final int maxRequest;

    private final Environment env;
    private final String token = newToken();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final DefaultRequestHandler requests;
    private volatile JSONRPCHandler rpc;

    protected A2aEndpoint(Environment env, String path, int maxRequest, int maxTasks, AgentExecutor agent) {
        this.env = env;
        this.path = path;
        this.maxRequest = maxRequest;
        var store = new BoundedTaskStore(maxTasks);
        var bus = new MainEventBus();
        var queues = new InMemoryQueueManager(store, bus);
        var processor = new MainEventBusProcessor(bus, store, PushNotificationSender.NOOP, queues);
        processor.start();
        requests = DefaultRequestHandler.builder().agentExecutor(agent).taskStore(store).queueManager(queues)
                .pushConfigStore(new InMemoryPushNotificationConfigStore()).mainEventBusProcessor(processor)
                .executor(executor).eventConsumerExecutor(executor)
                // the SDK refuses everything unless per-user task ownership is configured. There is one caller
                // here, checked by its token before a request reaches the SDK. Add ownership with a second caller.
                .authorizationRequired(false)
                .agentCompletionTimeoutSeconds(10).consumptionCompletionTimeoutSeconds(10).reconciliationTimeoutSeconds(10)
                .build();
    }

    @PreDestroy
    void stop() {
        executor.shutdownNow();
    }

    /** The credential our side was given. */
    public String token() {
        return token;
    }

    /** Where the front agent reaches this agent: over HTTP, like any remote one. */
    public String baseUrl() {
        return "http://127.0.0.1:" + env.getProperty("local.server.port", env.getProperty("server.port", "8080")) + path;
    }

    /** This agent's public Agent Card. */
    protected abstract AgentCard card();

    private JSONRPCHandler rpc() {
        // built on first use: the port is only known once the server is listening
        JSONRPCHandler handler = rpc;
        if (handler == null) synchronized (this) {
            if (rpc == null) rpc = new JSONRPCHandler(card(), requests, executor);
            handler = rpc;
        }
        return handler;
    }

    @GetMapping(value = "/.well-known/agent-card.json", produces = MediaType.APPLICATION_JSON_VALUE)
    protected String agentCard() throws Exception {
        return JsonUtil.toJson(card());
    }

    @PostMapping
    protected Object call(HttpServletRequest request) throws IOException {
        String auth = request.getHeader("Authorization");
        if (auth == null || !MessageDigest.isEqual(auth.getBytes(StandardCharsets.UTF_8),
                ("Bearer " + token).getBytes(StandardCharsets.UTF_8)))
            return ResponseEntity.status(401).header("WWW-Authenticate", "Bearer").build();
        byte[] bytes = request.getInputStream().readNBytes(maxRequest + 1);
        if (bytes.length > maxRequest) return ResponseEntity.status(413).build();

        Object id = null;
        try {
            A2ARequest<?> parsed = JSONRPCUtils.parseRequestBody(new String(bytes, StandardCharsets.UTF_8), "");
            id = parsed.getId();
            var context = new ServerCallContext(UnauthenticatedUser.INSTANCE, new java.util.HashMap<>(), Set.of(),
                    request.getHeader("A2A-Version"));
            if (parsed instanceof SendStreamingMessageRequest send) return stream(id, rpc().onMessageSendStream(send, context));
            A2AResponse<?> response;
            if (parsed instanceof SendMessageRequest send) response = rpc().onMessageSend(send, context);
            else if (parsed instanceof GetTaskRequest get) response = rpc().onGetTask(get, context);
            else if (parsed instanceof CancelTaskRequest cancel) response = rpc().onCancelTask(cancel, context);
            else return json(JSONRPCUtils.toJsonRPCErrorResponse(id, new MethodNotFoundError()));
            if (response.getError() != null) return json(JSONRPCUtils.toJsonRPCErrorResponse(id, response.getError()));
            Object result = response.getResult();
            return json(JSONRPCUtils.toJsonRPCResultResponse(id, parsed instanceof SendMessageRequest
                    ? ProtoUtils.ToProto.taskOrMessage((EventKind) result) : ProtoUtils.ToProto.task((Task) result)));
        } catch (Exception e) {
            A2AError error = e instanceof A2AError a2a ? a2a : new InvalidRequestError();
            return json(JSONRPCUtils.toJsonRPCErrorResponse(id, error));
        }
    }

    private static ResponseEntity<String> json(String body) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(body);
    }

    private SseEmitter stream(Object id, Flow.Publisher<SendStreamingMessageResponse> events) {
        SseEmitter emitter = new SseEmitter(30_000L);
        events.subscribe(new Flow.Subscriber<>() {
            private Flow.Subscription subscription;

            @Override
            public void onSubscribe(Flow.Subscription s) {
                subscription = s;
                s.request(1);
            }

            @Override
            public void onNext(SendStreamingMessageResponse event) {
                try {
                    String data = event.getError() != null
                            ? JSONRPCUtils.toJsonRPCErrorResponse(id, event.getError())
                            : JSONRPCUtils.toJsonRPCResultResponse(id, ProtoUtils.ToProto.taskOrMessageStream(event.getResult()));
                    // one event is one data line
                    emitter.send(SseEmitter.event().data(data.replace("\n", "").replace("\r", "")));
                    subscription.request(1);
                } catch (IOException | IllegalStateException e) {
                    subscription.cancel();
                }
            }

            @Override
            public void onError(Throwable error) {
                emitter.completeWithError(error);
            }

            @Override
            public void onComplete() {
                emitter.complete();
            }
        });
        return emitter;
    }

    private static String newToken() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
