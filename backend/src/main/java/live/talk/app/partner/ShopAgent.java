package live.talk.app.partner;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import live.talk.app.core.Pending;
import live.talk.app.core.RuleException;
import live.talk.app.services.Shop;
import org.a2aproject.sdk.server.agentexecution.AgentExecutor;
import org.a2aproject.sdk.server.agentexecution.RequestContext;
import org.a2aproject.sdk.server.tasks.AgentEmitter;
import org.a2aproject.sdk.spec.*;

/**
 * "Acme Shop Agent": another team's agent that owns the demo store's orders. It takes an order, charges the demo
 * credits, and says where an order is. A small scripted program: it knows a phone only by a random id.
 */
class ShopAgent implements AgentExecutor {
    private final Shop shop;

    ShopAgent(Shop shop) {
        this.shop = shop;
    }

    @Override
    public void execute(RequestContext context, AgentEmitter task) {
        Map<?, ?> data = data(context.getMessage());
        task.addTask(task.taskBuilder().status(new TaskStatus(TaskState.TASK_STATE_SUBMITTED))
                .history(List.of(context.getMessage())).build());
        String session = String.valueOf(data.get("session"));
        try {
            switch (String.valueOf(data.get("skill"))) {
                case "place-order" -> {
                    task.startWork(say(task, "Checking the prices and your credits."));
                    Shop.Order order = shop.place(session, new Pending.Order(items(data.get("items")),
                            data.get("total") instanceof Number n ? n.intValue() : -1, ""));
                    task.addArtifact(List.<Part<?>>of(new DataPart(receipt(order, shop.balance(session)))), null, "order-receipt", null);
                    task.complete(say(task, "Order " + order.id() + " is placed and paid: " + order.total() + " credits."));
                }
                case "track-order" -> {
                    task.startWork(say(task, "Looking up the order."));
                    Shop.Order order = shop.order(session, String.valueOf(data.get("orderId")));
                    task.addArtifact(List.<Part<?>>of(new DataPart(receipt(order, shop.balance(session)))), null, "order-status", null);
                    task.complete(say(task, "Order " + order.id() + ": " + order.status() + "."));
                }
                default -> task.reject(say(task, "I only take and track orders from the demo store."));
            }
        } catch (RuleException | ClassCastException | NumberFormatException e) {
            task.reject(say(task, e instanceof RuleException ? e.getMessage() : "That order is not one I can read."));
        }
    }

    private static Map<String, Object> receipt(Shop.Order order, int balance) {
        Map<String, Object> receipt = new LinkedHashMap<>();
        receipt.put("order", order.id());
        receipt.put("status", order.status());
        receipt.put("total", order.total());
        receipt.put("balance", balance);
        return receipt;
    }

    private static List<Pending.Order.Item> items(Object raw) {
        List<Pending.Order.Item> items = new ArrayList<>();
        if (raw instanceof List<?> list)
            for (Object o : list)
                if (o instanceof Map<?, ?> m && m.get("qty") instanceof Number q)
                    items.add(new Pending.Order.Item(String.valueOf(m.get("productId")), q.intValue()));
        return items;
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
