package live.talk.app.agent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import live.talk.app.services.PendingActions;
import live.talk.app.services.Usage;
import live.talk.app.web.StreamHub;
import org.springframework.stereotype.Component;

/**
 * The agents in the room, as the speaker's fleet screen shows them. Every phone talks to a front agent of its own (a
 * conversation with its own memory); this keeps what each one is doing right now: waiting for a free slot, the guard
 * reading, the model deciding, a tool running over MCP, a screen being drawn, or idle, and whether it waits for a
 * human tap. An agent is named by the order it woke up ("Agent 07"): no session id, message or tool argument is kept
 * or shown. Everything lives in memory and is forgotten with the night's usage.
 */
@Component
public class Fleet {
    /** status: queued, guard, thinking, tool, drawing, waiting, stopped, failed or idle. doing: the step in words. */
    public record Agent(String name, String status, String doing, int turns, long since) {}

    public record Line(String label, int count) {}

    /**
     * connections: live screens and phones. awake: agents that have talked tonight. working: agents in a turn.
     * capacity, busy and queued: the model slots the room shares.
     */
    public record Totals(int connections, int awake, int working, int waiting, int stopped, int failed, int idle,
                         int capacity, int busy, int queued, int turns, int toolCalls, int blocked) {}

    /** now: the server's clock, so the screen needs none of its own. */
    public record View(long now, boolean modelOn, Totals totals, List<Agent> agents, List<Line> services) {}

    /** One step of an agent's own turn, for its owner: what it was, which service carried it, how long, and the outcome. */
    public record Step(long at, String kind, String label, String service, Long ms, Boolean ok, String note) {}

    /** An agent as its own phone sees it. name is null while the agent has not woken up yet. */
    public record Mine(long now, boolean modelOn, String name, String status, String doing, long since, int turns,
                       int toolCalls, int blocked, List<Step> steps, List<Line> tools) {}

    private static final class Entry {
        final String name;
        String status = "idle", doing = "";
        int turns, tools, blocked;
        long since, last;
        final java.util.ArrayDeque<Step> steps = new java.util.ArrayDeque<>();
        final Map<String, Integer> used = new HashMap<>();

        Entry(String name, long now) {
            this.name = name;
            this.since = this.last = now;
        }
    }

    public static final int MAX_STEPS = 14;
    static final int MAX_AGENTS = 1000, SHOWN = 150;
    /** A guard stop or a failure stays on the screen for a few seconds, then the agent is idle again. */
    static final long NOTICE_MS = 20_000;

    private final Map<String, Entry> byId = new HashMap<>();
    private final Map<String, Integer> services = new HashMap<>();
    private int turns, toolCalls, blocked;
    private final AgentService agent;
    private final PendingActions pending;
    private final StreamHub hub;

    public Fleet(AgentService agent, PendingActions pending, StreamHub hub) {
        this.agent = agent;
        this.pending = pending;
        this.hub = hub;
    }

    /** The agent of this phone starts a turn: it waits for a slot first. */
    public synchronized void start(String session) {
        Entry e = entry(session);
        e.status = "queued";
        e.doing = "waiting for a free slot";
        e.since = e.last = System.currentTimeMillis();
        e.turns++;
        turns++;
    }

    /** One step of its loop, as the agent reports it. Only the tool's name and service are kept, never its arguments. */
    public synchronized void step(String session, AgentTools.Trail t) {
        Entry e = byId.get(session);
        if (e == null) return;
        long now = System.currentTimeMillis();
        if ("start".equals(t.phase())) {
            switch (t.kind()) {
                case "guard" -> { e.status = "guard"; e.doing = "the guard reads the message"; }
                case "model" -> { e.status = "thinking"; e.doing = "the model decides"; }
                case "app" -> { e.status = "drawing"; e.doing = "draws the screen (A2UI)"; }
                default -> { e.status = "tool"; e.doing = t.service() == null ? t.name() : t.service(); }
            }
            e.since = now;
        } else {
            if ("tool".equals(t.kind())) {
                toolCalls++;
                e.tools++;
                if (t.service() != null) {
                    services.merge(t.service(), 1, Integer::sum);
                    e.used.merge(t.service(), 1, Integer::sum);
                }
            }
            // its owner may read the steps of its own turns: the output is cut short and no one else ever sees it
            String note = t.output() == null ? null : t.output().length() > 300 ? t.output().substring(0, 300) + "…" : t.output();
            e.steps.addLast(new Step(now, t.kind(), t.name(), t.service(), t.ms(), t.ok(), note));
            while (e.steps.size() > MAX_STEPS) e.steps.removeFirst();
        }
        e.last = now;
    }

    /** The turn is over: how it ended decides what rests on the screen for a moment. */
    public synchronized void end(String session, Usage.Outcome outcome) {
        Entry e = byId.get(session);
        if (e == null) return;
        long now = System.currentTimeMillis();
        e.status = switch (outcome) {
            case BLOCKED -> "stopped";
            case FAILED -> "failed";
            default -> "idle";
        };
        e.doing = switch (outcome) {
            case BLOCKED -> "stopped by the guard";
            case FAILED -> "could not answer";
            default -> "";
        };
        if (outcome == Usage.Outcome.BLOCKED) {
            blocked++;
            e.blocked++;
        }
        e.since = e.last = now;
    }

    public synchronized void clear() {
        byId.clear();
        services.clear();
        turns = toolCalls = blocked = 0;
    }

    /** The agent of this phone, for this phone only. */
    public synchronized Mine mine(String session) {
        long now = System.currentTimeMillis();
        Entry e = byId.get(session);
        if (e == null) return new Mine(now, agent.enabled(), null, "idle", "", now, 0, 0, 0, List.of(), List.of());
        String status = e.status, doing = e.doing;
        if ((status.equals("stopped") || status.equals("failed")) && now - e.last > NOTICE_MS) { status = "idle"; doing = ""; }
        if (status.equals("idle") && pending.waiting(session)) { status = "waiting"; doing = "waits for your tap"; }
        List<Line> tools = e.used.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .map(x -> new Line(x.getKey(), x.getValue())).toList();
        return new Mine(now, agent.enabled(), e.name, status, doing, e.since, e.turns, e.tools, e.blocked, List.copyOf(e.steps), tools);
    }

    public synchronized View view() {
        long now = System.currentTimeMillis();
        AgentService.Load load = agent.load();
        List<Agent> all = new ArrayList<>();
        int working = 0, waiting = 0, stopped = 0, failed = 0, idle = 0;
        for (var item : byId.entrySet()) {
            Entry e = item.getValue();
            String status = e.status, doing = e.doing;
            long since = e.since;
            if ((status.equals("stopped") || status.equals("failed")) && now - e.last > NOTICE_MS) { status = "idle"; doing = ""; }
            if (status.equals("idle") && pending.waiting(item.getKey())) {
                status = "waiting";
                doing = "waits for a human tap";
            }
            switch (status) {
                case "waiting" -> waiting++;
                case "stopped" -> stopped++;
                case "failed" -> failed++;
                case "idle" -> idle++;
                default -> working++;
            }
            all.add(new Agent(e.name, status, doing, e.turns, since));
        }
        // the busiest first, then those waiting for a person, then the others by how recently they spoke
        all.sort(Comparator.comparingInt((Agent a) -> rank(a.status())).thenComparing(Comparator.comparingLong(Agent::since).reversed()));
        List<Agent> shown = all.size() > SHOWN ? List.copyOf(all.subList(0, SHOWN)) : List.copyOf(all);
        Map<String, Integer> top = new LinkedHashMap<>();
        services.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(8)
                .forEach(s -> top.put(s.getKey(), s.getValue()));
        List<Line> lines = top.entrySet().stream().map(s -> new Line(s.getKey(), s.getValue())).toList();
        return new View(now, agent.enabled(), new Totals(hub.connections(), byId.size(), working, waiting, stopped, failed, idle,
                load.capacity(), load.busy(), load.queued(), turns, toolCalls, blocked), shown, lines);
    }

    private static int rank(String status) {
        return switch (status) {
            case "idle" -> 3;
            case "waiting" -> 1;
            case "stopped", "failed" -> 2;
            default -> 0;
        };
    }

    private Entry entry(String session) {
        Entry e = byId.get(session);
        if (e != null) return e;
        if (byId.size() >= MAX_AGENTS) {
            // the one that has been quiet the longest makes room
            byId.entrySet().stream().filter(x -> x.getValue().status.equals("idle")).min(Comparator.comparingLong(x -> x.getValue().last))
                    .ifPresent(x -> byId.remove(x.getKey()));
        }
        e = new Entry("Agent " + String.format("%02d", byId.size() + 1), System.currentTimeMillis());
        byId.put(session, e);
        return e;
    }
}
