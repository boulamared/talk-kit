package live.talk.app.a2ui;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One A2UI v1.0 surface being built: a flat list of components and a data model. Services put figures in
 * the data model; components only point at them with {"@path": ...}.
 */
public final class Surface {
    public static final String VERSION = "1.0";
    public static final String CATALOG = "urn:demo-conf:a2ui:catalog:v1";
    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    /** The big screen draws from its own, smaller catalog. */
    public static final String STAGE_CATALOG = "urn:demo-conf:a2ui:catalog:stage:v1";

    private final String id;
    private final String catalog;
    private final Map<String, ObjectNode> components = new LinkedHashMap<>();
    private final ObjectNode data = JSON.objectNode();

    public Surface(String id) {
        this(id, CATALOG);
    }

    public Surface(String id, String catalog) {
        this.id = id;
        this.catalog = catalog;
    }

    public String id() {
        return id;
    }

    public ObjectNode data() {
        return data;
    }

    /** The components, by id, for copying into another surface. */
    public Map<String, ObjectNode> components() {
        return java.util.Collections.unmodifiableMap(components);
    }

    /** Adds (or replaces) a component and returns it, so more properties can be set. */
    public ObjectNode add(String componentId, String type) {
        ObjectNode component = JSON.objectNode().put("id", componentId).put("component", type);
        components.put(componentId, component);
        return component;
    }

    public String text(String componentId, String type, String text) {
        add(componentId, type).put("text", text);
        return componentId;
    }

    public String group(String componentId, String type, List<String> children) {
        ArrayNode list = add(componentId, type).putArray("children");
        children.forEach(list::add);
        return componentId;
    }

    public String group(String componentId, String type, String... children) {
        return group(componentId, type, new ArrayList<>(Arrays.asList(children)));
    }

    public String button(String componentId, String label, boolean primary, String event, ObjectNode context) {
        ObjectNode button = add(componentId, "Button").put("label", label).put("primary", primary);
        button.set("action", event(event, context));
        return componentId;
    }

    public static ObjectNode event(String name, ObjectNode context) {
        ObjectNode action = JSON.objectNode();
        ObjectNode event = action.putObject("event").put("name", name);
        if (context != null) event.set("context", context);
        return action;
    }

    public static ObjectNode path(String pointer) {
        return JSON.objectNode().put("@path", pointer);
    }

    public static ObjectNode context() {
        return JSON.objectNode();
    }

    private ArrayNode componentList() {
        ArrayNode list = JSON.arrayNode();
        for (ObjectNode c : components.values()) {
            ObjectNode copy = c.deepCopy();
            // the phone's cards share one design; the big screen has its own catalog
            if (catalog.equals(CATALOG)) Design.dress(copy);
            list.add(copy);
        }
        return list;
    }

    private static ObjectNode message() {
        return JSON.objectNode().put("version", VERSION);
    }

    /** createSurface with its components and data inline, as v1.0 allows. */
    public JsonNode create() {
        ObjectNode message = message();
        ObjectNode create = message.putObject("createSurface").put("surfaceId", id).put("catalogId", catalog);
        create.set("components", componentList());
        create.set("dataModel", data.deepCopy());
        return message;
    }

    /** The messages that bring a surface the phone already has up to date. */
    public List<JsonNode> update() {
        ObjectNode model = message();
        ObjectNode dataUpdate = model.putObject("updateDataModel").put("surfaceId", id).put("path", "/");
        dataUpdate.set("value", data.deepCopy());
        ObjectNode components = message();
        components.putObject("updateComponents").put("surfaceId", id).set("components", componentList());
        return List.of(model, components);
    }
}
