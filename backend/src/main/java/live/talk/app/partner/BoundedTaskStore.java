package live.talk.app.partner;

import java.util.ArrayDeque;
import java.util.Deque;
import org.a2aproject.sdk.jsonrpc.common.wrappers.ListTasksResult;
import org.a2aproject.sdk.server.ServerCallContext;
import org.a2aproject.sdk.server.tasks.InMemoryTaskStore;
import org.a2aproject.sdk.server.tasks.TaskStateProvider;
import org.a2aproject.sdk.server.tasks.TaskStore;
import org.a2aproject.sdk.spec.ListTasksParams;
import org.a2aproject.sdk.spec.Task;

/** The SDK's in-memory store never forgets; this keeps only the newest tasks. */
class BoundedTaskStore implements TaskStore, TaskStateProvider {
    private final InMemoryTaskStore store = new InMemoryTaskStore();
    private final Deque<String> ids = new ArrayDeque<>();
    private final int max;

    BoundedTaskStore(int max) {
        this.max = max;
    }

    @Override
    public synchronized void save(Task task, boolean replicated) {
        if (store.get(task.id()) == null) {
            ids.add(task.id());
            while (ids.size() > max) store.delete(ids.remove());
        }
        store.save(task, replicated);
    }

    @Override
    public Task get(String id) { return store.get(id); }

    @Override
    public synchronized void delete(String id) {
        ids.remove(id);
        store.delete(id);
    }

    @Override
    public ListTasksResult list(ListTasksParams params, ServerCallContext context) { return store.list(params, context); }

    @Override
    public boolean isTaskActive(String id) { return store.isTaskActive(id); }

    @Override
    public boolean isTaskFinalized(String id) { return store.isTaskFinalized(id); }
}
