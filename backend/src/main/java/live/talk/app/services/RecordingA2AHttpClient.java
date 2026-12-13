package live.talk.app.services;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import org.a2aproject.sdk.client.http.A2AHttpClient;
import org.a2aproject.sdk.client.http.A2AHttpResponse;
import org.a2aproject.sdk.client.http.JdkA2AHttpClient;
import org.a2aproject.sdk.client.http.ServerSentEvent;

/**
 * The SDK's HTTP client, keeping a copy of what is sent and received so the phone can show the real
 * messages. The credential is never copied.
 */
class RecordingA2AHttpClient implements A2AHttpClient {
    private static final int MAX_LINES = 30, MAX_BODY = 4000;

    private final A2AHttpClient real = new JdkA2AHttpClient();
    private final List<PartnerDesk.Wire> wire = new ArrayList<>();

    synchronized List<PartnerDesk.Wire> wire() {
        return List.copyOf(wire);
    }

    private synchronized void add(String direction, String label, String body) {
        // a file travels as one long run of base64: it is the person's own CV, and it is not worth showing
        String shown = body.replaceAll("\"[A-Za-z0-9+/=]{300,}\"", "\"(the file's contents, not shown)\"");
        if (wire.size() < MAX_LINES)
            wire.add(new PartnerDesk.Wire(direction, label, shown.length() > MAX_BODY ? shown.substring(0, MAX_BODY) + "…" : shown));
    }

    @Override
    public GetBuilder createGet() {
        GetBuilder get = real.createGet();
        return new GetBuilder() {
            private String path = "";

            @Override public GetBuilder url(String url) { path = java.net.URI.create(url).getPath(); get.url(url); return this; }
            @Override public GetBuilder addHeaders(Map<String, String> headers) { get.addHeaders(headers); return this; }
            @Override public GetBuilder addHeader(String name, String value) { get.addHeader(name, value); return this; }
            @Override public GetBuilder followRedirects(boolean follow) { get.followRedirects(follow); return this; }

            @Override
            public A2AHttpResponse get() throws IOException, InterruptedException {
                add("sent", "GET " + path, "");
                A2AHttpResponse response = get.get();
                add("received", "HTTP " + response.status(), response.body());
                return response;
            }

            @Override
            public CompletableFuture<Void> getAsyncSSE(Consumer<ServerSentEvent> event, Consumer<Throwable> error, Runnable done)
                    throws IOException, InterruptedException {
                return get.getAsyncSSE(event, error, done);
            }
        };
    }

    @Override
    public PostBuilder createPost() {
        PostBuilder post = real.createPost();
        return new PostBuilder() {
            private String path = "", body = "";
            private final List<String> headers = new ArrayList<>();

            @Override public PostBuilder url(String url) { path = java.net.URI.create(url).getPath(); post.url(url); return this; }

            @Override
            public PostBuilder addHeaders(Map<String, String> all) {
                all.forEach(this::note);
                post.addHeaders(all);
                return this;
            }

            @Override
            public PostBuilder addHeader(String name, String value) {
                note(name, value);
                post.addHeader(name, value);
                return this;
            }

            private void note(String name, String value) {
                if (name.equalsIgnoreCase("A2A-Version")) headers.add(name + ": " + value);
                if (name.equalsIgnoreCase("Authorization")) headers.add(name + ": Bearer ••••••");
            }

            @Override public PostBuilder body(String text) { body = text; post.body(text); return this; }
            @Override public PostBuilder followRedirects(boolean follow) { post.followRedirects(follow); return this; }

            private void sent() {
                add("sent", "POST " + path + (headers.isEmpty() ? "" : " · " + String.join(" · ", headers)), body);
            }

            @Override
            public A2AHttpResponse post() throws IOException, InterruptedException {
                sent();
                A2AHttpResponse response = post.post();
                add("received", "HTTP " + response.status(), response.body());
                return response;
            }

            @Override
            public CompletableFuture<Void> postAsyncSSE(Consumer<ServerSentEvent> event, Consumer<Throwable> error, Runnable done)
                    throws IOException, InterruptedException {
                sent();
                return post.postAsyncSSE(e -> {
                    add("received", "stream event", e.data());
                    event.accept(e);
                }, error, done);
            }
        };
    }

    @Override
    public DeleteBuilder createDelete() {
        return real.createDelete();
    }
}
